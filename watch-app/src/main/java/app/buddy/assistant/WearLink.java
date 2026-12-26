package app.buddy.assistant;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The connection to Buddy on the phone: one for the whole app, whichever screen shows. It is there while the app is in
 * front and for a minute after that, comes back by itself when it is lost, and keeps what the phone last said.
 *
 * Everything here is for the main thread, except sound(). A connection has a thread that connects and then reads, and one
 * that writes; both only hand their results over to the main thread.
 *
 * What the watch says is {"op": ...}; with an "id" the phone answers {"re": id, ...}. Only a message to an agent is ever
 * said twice, under the same number, so the phone takes it once. Anything else that gets lost fails where the user sees it.
 */
final class WearLink {
    /** How the connection is: no phone yet, not needed, on its way, there, lost and tried again, or given up. */
    enum At { NEW, OFF, CALLING, ON, LOST, OUT }

    /** Why there is none, once it is given up. */
    enum Trouble { NONE, FAR, BLUETOOTH, PERMISSION, STRANGER, WRONG, VERSION, WINDOW, DENIED, KEY }

    /** The end of a request. No answer: it got lost, or the phone took too long. An answer and an error: the phone's no. */
    interface Answer {
        void done(JSONObject answer, String error);
    }

    /** A way to a phone: Bluetooth, or in a build for testing the phone inside the app. */
    interface Phone {
        Road road(String address, UUID service) throws IOException;
    }

    /** What only a build for testing has (watch-app/src/debug): a phone to try the app with, and what it can be made to do. */
    interface Demo extends Phone {
        String[] tricks();

        void trick(int which);

        /** Makes a phone's screen look like a round watch. */
        void dress(WearRound screen);
    }

    /** One connection's two streams. close() may come from any thread and ends whatever waits. */
    abstract static class Road {
        abstract void connect() throws IOException;

        abstract InputStream in() throws IOException;

        abstract OutputStream out() throws IOException;

        abstract void close();
    }

    /** A message on its way to an agent. */
    static final class Outgoing {
        /**
         * The phone takes a number only once. So the words keep theirs as long as nobody knows whether they arrived, also when
         * the user sends them again, and get a new one when the phone has said what became of them.
         */
        String n;
        final String text, chat;
        /** What a new chat starts with; null for an existing chat, or for what the phone takes by itself. */
        final JSONObject fresh;
        private final long tapped = SystemClock.elapsedRealtime();
        private boolean asked;
        /** Another message was sent before this one's end was known: it isn't sent again by itself. */
        private boolean replaced;
        /** Why it didn't go; null while it's on its way. */
        String error;
        /** The chat it is in, once the phone has it. */
        String went;

        Outgoing(String n, String text, String chat, JSONObject fresh) {
            this.n = n;
            this.text = text;
            this.chat = chat;
            this.fresh = fresh;
        }
    }

    private static final class Ask {
        final Answer to;
        final Runnable late;

        Ask(Answer to, Runnable late) {
            this.to = to;
            this.late = late;
        }
    }

    /** One thing to write: a text, or sound. Neither: the end. */
    private static final class Item {
        final String json;
        final byte[] sound;
        final int id;

        Item(String json, byte[] sound, int id) {
            this.json = json;
            this.sound = sound;
            this.id = id;
        }
    }

    private static final int CONNECT_MS = 15_000, STAY_MS = 60_000, RESEND_MS = 60_000, TRIES = 4;
    /** How long an answer may take: the phone may be busy, or it says that it waits for a yes of its user ("asking"). */
    private static final int SOON_MS = 35_000, CONFIRM_MS = 330_000;

    private static WearLink one;
    private static Boolean debuggable;

    final Context c;
    final Handler main = new Handler(Looper.getMainLooper());
    /** Null in every release. */
    final Demo demo;
    At at;
    Trouble trouble = Trouble.NONE;
    /** The error behind the trouble, when its own words help. */
    String detail = "";
    WearState state;
    /** The chat that is open, as last heard of. */
    WearState.Open open;
    /** The code to compare while a phone is being added, and whether the phone has said yes. */
    String code;
    boolean allowed;
    /** A question waits that no screen has shown yet: the user was talking, or the watch was dark. */
    boolean missed;
    /** Messages that didn't go while nobody was looking: their words show on the next screens, one on each. */
    final ArrayDeque<Outgoing> unsent = new ArrayDeque<>();
    /** A question has just got its answer in the user's own words: its screen, which is under WearTalk, still has to say so. */
    boolean answered;

    /** The screen in front: it is told of everything new. */
    private WearScreen screen, opener;
    private volatile Conn conn;
    private final SparseArray<Ask> asks = new SparseArray<>();
    private int lastId, lastTalk = (int) (SystemClock.uptimeMillis() & 0xFFFFFF), shot;
    private int started, tries;
    private boolean locked, dark;
    /** The app is in front of someone who may look at it. */
    boolean front;
    private String openId, lastCard = "";
    private Outgoing out;
    private final Runnable retry = this::connect, leave = this::leave, expire = this::carryOn, watch = this::watch;

    static WearLink get(Context c) {
        if (one == null) one = new WearLink(c.getApplicationContext());
        return one;
    }

    private WearLink(Context c) {
        this.c = c;
        demo = demo(c);
        at = WearSecrets.paired(c) ? At.OFF : At.NEW;
        BroadcastReceiver switched = new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON && front && at == At.OUT) again();
            }
        };
        c.registerReceiver(switched, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
    }

    static boolean debuggable(Context c) {
        if (debuggable == null) debuggable = (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        return debuggable;
    }

    /** The phone inside the app, whose class only a build for testing has. */
    private static Demo demo(Context c) {
        if (!debuggable(c) || !WearSecrets.sp(c).getBoolean("sample", true)) return null;
        try {
            return (Demo) Class.forName("app.buddy.assistant.WearStub").getDeclaredConstructor(Context.class).newInstance(c);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ who looks

    /** A screen of the app starts or stops showing. From one screen to the next there is always at least one. */
    void shows(boolean yes) {
        started += yes ? 1 : -1;
        look();
    }

    /** This screen is in front now. The one before it isn't stopped, only covered (see WearScreen.front), so it's told here. */
    void in(WearScreen s) {
        WearScreen was = screen;
        screen = s;
        if (was != null && was != s) was.unseen();
    }

    void gone(WearScreen s) {
        if (screen == s) screen = null;
    }

    /** The watch is locked, or its display went dark or into its resting state. */
    void hidden(boolean locked, boolean dark) {
        this.locked = locked;
        this.dark = dark;
        look();
    }

    private void look() {
        boolean now = started > 0 && !locked && !dark;
        if (now == front) return;
        front = now;
        main.removeCallbacks(leave);
        if (at == At.ON) front();
        if (front) {
            tries = 0;
            if (at == At.OFF || at == At.LOST || at == At.OUT) connect();
        } else {
            main.removeCallbacks(retry);
            // a locked watch lets go at once, otherwise it stays for a moment, as the arm may come up again
            if (locked && code == null) leave();
            else main.postDelayed(leave, STAY_MS);
        }
    }

    private void front() {
        tell(json("front", "on", front, "locked", locked, "w", WearUi.width, "h", WearUi.height));
    }

    private void leave() {
        Conn was = conn;
        if (front || at == At.NEW && was == null) return;
        conn = null;
        if (was != null) was.finish();
        code = null;
        at = WearSecrets.paired(c) ? At.OFF : At.NEW;
        drop();
    }

    // ------------------------------------------------------------ the connection

    /** The user's own tap on Try again. */
    void again() {
        tries = 0;
        connect();
    }

    private void connect() {
        main.removeCallbacks(retry);
        if (conn != null || !front) return;
        byte[] id = WearSecrets.id(c);
        if (!WearSecrets.paired(c) || id == null) {
            status(At.NEW, Trouble.NONE);
            return;
        }
        status(At.CALLING, Trouble.NONE);
        conn = new Conn(WearSecrets.address(c), null);
        conn.start();
    }

    /** Adds a phone: the screen is told when there is a code to compare. The phone before stays until this one is kept. */
    void pair(String address, String name) {
        Conn was = conn;
        conn = null;
        if (was != null) was.close();
        main.removeCallbacks(retry);
        drop();
        code = null;
        allowed = false;
        status(At.CALLING, Trouble.NONE);
        conn = new Conn(address, name);
        conn.start();
    }

    /** The user says that both codes are the same. */
    void same() {
        if (conn != null) conn.same.countDown();
    }

    /** Ends a pairing that isn't finished, and goes back to the phone from before if there is one. */
    void cancelPair() {
        Conn was = conn;
        if (at == At.ON || was != null && !was.pairs) return;
        conn = null;
        if (was != null) was.close();
        code = null;
        status(WearSecrets.paired(c) ? At.OFF : At.NEW, Trouble.NONE);
        again();
    }

    void forget() {
        Conn was = conn;
        conn = null;
        if (was != null) was.close();
        main.removeCallbacks(retry);
        WearSecrets.forget(c);
        state = null;
        open = null;
        openId = null;
        lastCard = "";
        missed = false;
        drop();
        unsent.clear(); // (after drop, which may bring one back)
        status(At.NEW, Trouble.NONE);
    }

    private void status(At now, Trouble why) {
        at = now;
        trouble = why;
        if (why == Trouble.NONE) detail = "";
        if (screen != null) screen.link();
    }

    private void on(Conn from) {
        if (from != conn) return;
        tries = 0;
        code = null;
        if (from.pairs) {
            state = null;
            open = null;
            openId = null;
            unsent.clear();
        }
        // the phone hears first that the watch is in front: what a screen asks for as it learns of the connection comes after
        at = At.ON;
        front();
        if (openId != null) tell(json("open", "chat", openId));
        status(At.ON, Trouble.NONE);
        main.removeCallbacks(watch);
        main.postDelayed(watch, 5000);
        carryOn();
        // (the pairing's screen may have been left meanwhile)
        if (!front) main.postDelayed(leave, STAY_MS);
    }

    /** The connection has ended, or there never was one. */
    private void over(Conn from, Trouble why, String text) {
        if (from != conn) return;
        conn = null;
        from.close(); // (when the phone says goodbye, it is still open)
        code = null;
        detail = text;
        drop();
        if (from.pairs && from.link == null) {
            status(WearSecrets.paired(c) ? At.OUT : At.NEW, why);
        } else if (!front) {
            status(At.OFF, Trouble.NONE);
        } else if (why == Trouble.FAR && tries < TRIES) {
            // a lost connection is an ordinary thing: the screen stays as it is while a few more tries go on
            main.postDelayed(retry, 1000L << tries++);
            status(At.LOST, Trouble.NONE);
        } else {
            status(At.OUT, why);
        }
        carryOn();
    }

    /** Whatever still waited for an answer won't get one. */
    private void drop() {
        main.removeCallbacks(watch);
        shot = 0;
        while (asks.size() > 0) {
            Ask a = asks.valueAt(0);
            asks.removeAt(0);
            main.removeCallbacks(a.late);
            a.to.done(null, c.getString(R.string.wear_not_connected));
        }
    }

    /** A write that takes far too long: the phone is gone without a word. */
    private void watch() {
        Conn x = conn;
        if (x == null) return;
        long since = x.writes;
        if (since != 0 && SystemClock.elapsedRealtime() - since > WatchWire.STUCK_MS) x.close();
        else main.postDelayed(watch, 5000);
    }

    // ------------------------------------------------------------ saying things

    /** {"op": op, key: value, ...}. A null value is said as null. */
    static JSONObject json(String op, Object... pairs) {
        JSONObject o = new JSONObject();
        try {
            o.put("op", op);
            for (int i = 0; i < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1] == null ? JSONObject.NULL : pairs[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e); // (only for a number that is none)
        }
        return o;
    }

    private boolean ready() {
        return at == At.ON && conn != null;
    }

    /** Says something that needs no answer. Without a connection it is dropped: what counts is said again when there is one. */
    void tell(JSONObject o) {
        if (ready()) conn.queue.offer(new Item(o.toString(), null, 0));
    }

    /** Says something and hears the answer, or the end of it, on the main thread. */
    void ask(JSONObject o, Answer to) {
        if (!ready()) {
            main.post(() -> to.done(null, c.getString(R.string.wear_not_connected)));
            return;
        }
        int id = ++lastId;
        try {
            o.put("id", id);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        Runnable late = () -> answered(id, null, c.getString(R.string.wear_no_answer));
        asks.put(id, new Ask(to, late));
        main.postDelayed(late, SOON_MS);
        conn.queue.offer(new Item(o.toString(), null, id));
    }

    private void answered(int id, JSONObject answer, String error) {
        Ask a = asks.get(id);
        if (a == null) return;
        asks.remove(id);
        if (shot == id) shot = 0;
        main.removeCallbacks(a.late);
        a.to.done(answer, error);
    }

    private void asking(int id) {
        Ask a = asks.get(id);
        if (a == null) return;
        main.removeCallbacks(a.late);
        main.postDelayed(a.late, CONFIRM_MS);
        if (screen != null) screen.asking();
    }

    /** Asks for one picture of what the agent sees; it comes to the screen's picture(), and only a no comes to this. */
    void shot(String chat, Answer no) {
        if (shot != 0) return;
        ask(json("shot", "chat", chat), no);
        if (ready()) shot = lastId;
    }

    /** The chat whose messages the phone sends, for this screen. */
    void open(WearScreen by, String chat) {
        opener = by;
        if (open != null && !chat.equals(open.id)) open = null;
        openId = chat;
        tell(json("open", "chat", chat));
    }

    /** Whether the chat the phone tells about is still the one this screen wanted. */
    boolean opened(WearScreen by) {
        return opener == by;
    }

    /** The screen that wanted a chat is gone, unless another one has opened one meanwhile: that one comes first. */
    void close(WearScreen by) {
        if (opener != by) return;
        opener = null;
        openId = null;
        tell(json("close"));
    }

    /**
     * Sends a message, again under the same number if the connection breaks, but only within a minute: after that the user
     * is asked, who may have long forgotten it. The screen in front hears of the end in sent(), never before this returns.
     * Only the last one is on its way: the one before, if it didn't arrive, comes back to the user, too.
     */
    void send(Outgoing m) {
        Outgoing before = out;
        out = m;
        if (before != null && before != m && !before.n.equals(m.n)) {
            before.replaced = true;
            if (!before.asked) back(before, c.getString(R.string.wear_not_sent));
        }
        // (whoever taps Send wants the connection back, too)
        if (at == At.OUT) again();
        carryOn();
    }

    private void carryOn() {
        Outgoing m = out;
        main.removeCallbacks(expire);
        if (m == null || m.asked) return;
        long left = m.tapped + RESEND_MS - SystemClock.elapsedRealtime();
        if (left <= 0 || at == At.OUT || at == At.NEW) {
            out = null;
            m.error = c.getString(R.string.wear_not_sent);
            // (a moment later: a screen that sends as it opens isn't the one in front yet)
            main.post(() -> sent(m));
            return;
        }
        main.postDelayed(expire, left + 100);
        if (!ready()) return;
        JSONObject o = json("send", "n", m.n, "chat", m.chat, "text", m.text);
        try {
            if (m.fresh != null) o.put("fresh", m.fresh);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        m.asked = true;
        ask(o, (answer, error) -> {
            m.asked = false;
            boolean lost = answer == null && !c.getString(R.string.wear_too_long).equals(error);
            if (out != m && !m.replaced) return;
            if (lost && !m.replaced) {
                // nobody knows whether it arrived: the same number again, now or when the connection is back
                main.post(expire);
                return;
            }
            if (answer != null && error != null) m.n = WatchWire.number();
            if (answer != null && error == null) m.went = WearState.text(answer, "chat").isEmpty() ? m.chat : WearState.text(answer, "chat");
            if (m.replaced) {
                if (error != null) back(m, lost ? c.getString(R.string.wear_not_sent) : error);
                return;
            }
            out = null;
            main.removeCallbacks(expire);
            m.error = error;
            sent(m);
        });
    }

    /** A message that another one has replaced didn't arrive: its words show on the next screen that can show them. */
    private void back(Outgoing m, String error) {
        m.error = error;
        unsent.add(m);
        main.post(() -> {
            if (screen != null && front && (conn == null || !conn.pairs)) screen.catchUp();
        });
    }

    private void sent(Outgoing m) {
        if (screen != null) screen.sent(m);
        else if (m.error != null) unsent.add(m);
    }

    /** Starts a dictation and returns its number; the sound follows with sound(), and the words come to heard(). */
    int talk() {
        int t = ++lastTalk;
        tell(json("talk", "t", t, "enc", "pcm16"));
        return t;
    }

    /** From the microphone's thread. */
    void sound(byte[] pcm) {
        Conn x = conn;
        if (x != null) x.queue.offer(new Item(null, pcm, 0));
    }

    // ------------------------------------------------------------ hearing things

    private void heard(Conn from, WatchWire.Frame f) throws IOException, JSONException {
        if (f.kind == WatchWire.PICTURE) {
            Bitmap b = WearShot.read(f.data);
            main.post(() -> {
                if (from != conn || shot == 0) return;
                Ask a = asks.get(shot);
                asks.remove(shot);
                shot = 0;
                if (a != null) main.removeCallbacks(a.late);
                if (screen != null) screen.picture(b);
            });
            return;
        }
        if (f.kind != WatchWire.JSON) return;
        JSONObject o = new JSONObject(f.json());
        String push = o.optString("push");
        Runnable r = null;
        if (o.has("re")) {
            String error = WearState.text(o, "error");
            r = "asking".equals(push) ? () -> asking(o.optInt("re")) : () -> answered(o.optInt("re"), o, error.isEmpty() ? null : error);
        } else if ("state".equals(push)) {
            WearState s = WearState.of(o);
            r = () -> state(s);
        } else if ("chat".equals(push)) {
            WearState.Open s = WearState.open(o);
            r = () -> {
                if (!s.id.equals(openId)) return;
                open = s;
                if (screen != null) screen.chat();
            };
        } else if ("ended".equals(push)) {
            r = () -> {
                if (screen != null) screen.ended(WearState.text(o, "chat"), WearState.text(o, "run"), WearState.text(o, "outcome"));
            };
        } else if ("heard".equals(push)) {
            r = () -> {
                if (screen != null) screen.heard(o.optInt("t"), WearState.text(o, "text"), o.optBoolean("final"), WearState.text(o, "error"));
            };
        } else if ("removed".equals(push)) {
            // the owner took this watch off the list. It still keeps its key: only the user here can make it forget a phone
            r = () -> over(from, Trouble.STRANGER, "");
        }
        if (r == null) return;
        Runnable then = r;
        main.post(() -> {
            if (from == conn) then.run();
        });
    }

    private void state(WearState s) {
        boolean phoneCard = state != null && state.phoneCard;
        state = s;
        if (screen != null) screen.state();
        String now = s.card != null ? s.card.id : "";
        boolean news = !now.isEmpty() && !now.equals(lastCard) || s.phoneCard && !phoneCard && s.card == null;
        if (!now.isEmpty()) lastCard = now;
        missed = news || missed && (s.card != null || s.phoneCard);
        if (!missed || screen == null || !front) return;
        if (news) screen.card();
        else screen.catchUp();
    }

    // ------------------------------------------------------------ one connection

    private final class Conn extends Thread {
        final LinkedBlockingQueue<Item> queue = new LinkedBlockingQueue<>();
        final CountDownLatch same = new CountDownLatch(1);
        final boolean pairs;
        private final String address, phone;
        private volatile Road road;
        private volatile boolean closed;
        volatile WatchWire.Link link;
        /** Since when the writer waits for Bluetooth, 0 when it doesn't. */
        volatile long writes;
        private boolean greets;
        private final Runnable limit = this::close;

        /** @param phone the name of a phone to add, or null for the one this watch belongs to */
        Conn(String address, String phone) {
            super("buddy-link");
            this.address = address;
            this.phone = phone;
            pairs = phone != null;
        }

        /** After so long the connection is closed, whatever it waits for: a Bluetooth read has no limit of its own. */
        private void within(long ms) {
            main.removeCallbacks(limit);
            if (ms > 0) main.postDelayed(limit, ms);
        }

        /** From any thread, and never waited for: on some watches a close takes a while itself. */
        void close() {
            if (closed) return;
            closed = true;
            queue.offer(new Item(null, null, 0));
            same.countDown();
            Road r = road;
            if (r != null) new Thread(r::close, "buddy-close").start();
        }

        /** Closes once what is in the queue is written. */
        void finish() {
            queue.offer(new Item(null, null, 0));
            main.postDelayed(limit, 3000);
        }

        @Override
        public void run() {
            Trouble why = Trouble.FAR;
            String text = "";
            try {
                link = reach();
                within(0);
                Thread writer = new Thread(this::write, "buddy-say");
                writer.start();
                main.post(() -> on(this));
                while (!closed) heard(this, link.in.read());
            } catch (WatchWire.Refused e) {
                why = e.why == WatchWire.UNKNOWN || e.why == WatchWire.ADDRESS ? Trouble.STRANGER : e.why == WatchWire.NO_WINDOW ? Trouble.WINDOW
                        : e.why == WatchWire.DENIED ? Trouble.DENIED : e.why == WatchWire.VERSION ? Trouble.VERSION : Trouble.WRONG;
            } catch (NoBluetooth e) {
                why = Trouble.BLUETOOTH;
            } catch (NoKey e) {
                why = Trouble.KEY;
                text = String.valueOf(e.getMessage());
            } catch (SecurityException e) {
                why = Trouble.PERMISSION;
            } catch (JSONException e) {
                why = Trouble.WRONG;
            } catch (IOException e) {
                // a phone with another key for this watch just hangs up. So does one that is gone: hence the tries before
                if (greets && !closed && !pairs && tries >= TRIES) why = Trouble.STRANGER;
            } catch (InterruptedException e) {
                // (nobody interrupts this thread)
            }
            within(0);
            Trouble end = why;
            String words = text;
            closed = true;
            queue.offer(new Item(null, null, 0));
            if (road != null) road.close();
            main.post(() -> over(this, end, words));
        }

        /**
         * The phone may have both Buddy and Buddy Code, each with a service of its own. An app that isn't there, or that says
         * that it isn't waiting for this watch, leaves the other one to try.
         */
        private WatchWire.Link reach() throws IOException, InterruptedException {
            UUID[] all = WatchWire.services(WearSecrets.service(c), pairs, "app.buddy.code".equals(c.getPackageName()));
            WatchWire.Refused no = null;
            for (int i = 0; ; i++) {
                boolean last = i == all.length - 1 || demo != null;
                try {
                    return call(all[i]);
                } catch (WatchWire.Refused e) {
                    if (last || !WatchWire.other(e.why)) throw e;
                    no = e;
                } catch (NoBluetooth | NoKey e) {
                    throw e;
                } catch (IOException e) {
                    if (closed || greets) throw e;
                    if (last) throw no != null ? no : e; // (what an app said tells more than that the other isn't there)
                }
                greets = false;
                road.close();
            }
        }

        private WatchWire.Link call(UUID service) throws IOException, InterruptedException {
            within(CONNECT_MS);
            Phone way = demo != null ? demo : WearLink::bluetooth;
            road = way.road(address, service);
            if (closed) throw new EOFException("closed");
            road.connect();
            if (closed) throw new EOFException("closed");
            InputStream in = new BufferedInputStream(road.in());
            within(WatchWire.PROVE_MS);
            greets = true;
            WatchWire.Link l = pairs ? add(in, road.out(), service.toString()) : greet(in, road.out());
            greets = false;
            WearSecrets.service(c, service.toString());
            return l;
        }

        private WatchWire.Link greet(InputStream in, OutputStream out) throws IOException {
            byte[] key = WearSecrets.key(c), id = WearSecrets.id(c);
            if (key == null || id == null) throw new NoKey(c.getString(R.string.wear_key_gone));
            return WatchWire.hello(in, out, id, key);
        }

        /** Adds this watch: the code, the phone's yes, the tap here, and then the proof on both sides. */
        private WatchWire.Link add(InputStream in, OutputStream out, String service) throws IOException, InterruptedException {
            WatchWire.WatchPairing p = WatchWire.pair(in, out, Build.MODEL);
            within(WatchWire.PAIR_MS);
            main.post(() -> {
                if (conn != this) return;
                code = WatchWire.shown(p.code);
                if (screen != null) screen.link();
            });
            p.phoneSaidYes();
            main.post(() -> {
                if (conn != this) return;
                allowed = true;
                if (screen != null) screen.link();
            });
            same.await();
            if (closed) throw new EOFException("closed");
            within(WatchWire.PROVE_MS);
            WatchWire.Link l = p.finish();
            try {
                WearSecrets.keep(c, address, phone, service, l.id, p.key);
            } catch (Exception e) {
                throw new NoKey(String.valueOf(e.getMessage()));
            }
            return l;
        }

        private void write() {
            try {
                while (true) {
                    Item i = queue.take();
                    if (i.json == null && i.sound == null) break;
                    writes = SystemClock.elapsedRealtime();
                    try {
                        if (i.json != null) link.out.json(i.json);
                        else link.out.write(WatchWire.AUDIO, i.sound, 0, i.sound.length);
                    } catch (WatchWire.TooBig e) {
                        main.post(() -> answered(i.id, null, c.getString(R.string.wear_too_long)));
                    }
                    writes = 0;
                }
            } catch (IOException | InterruptedException e) {
                // the reader hears of it too, and says so
            }
            close();
        }
    }

    private static final class NoBluetooth extends IOException {
    }

    private static final class NoKey extends IOException {
        NoKey(String why) {
            super(why);
        }
    }

    // ------------------------------------------------------------ Bluetooth

    /** The service of the app on the phone, found by its number. Both devices are paired in Android already: nothing is searched. */
    private static Road bluetooth(String address, UUID service) throws IOException {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) throw new NoBluetooth();
        BluetoothSocket s = a.getRemoteDevice(address).createRfcommSocketToServiceRecord(service);
        return new Road() {
            @Override
            void connect() throws IOException {
                s.connect();
            }

            @Override
            InputStream in() throws IOException {
                return s.getInputStream();
            }

            @Override
            OutputStream out() throws IOException {
                return s.getOutputStream();
            }

            @Override
            void close() {
                try {
                    s.close();
                } catch (IOException e) {
                    // it is over either way
                }
            }
        };
    }
}
