package app.buddy.assistant;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The user's watches: which ones were added, the Bluetooth socket they come to, and the threads of each connection. How the
 * two sides know each other is WatchWire's, what a watch sees and may do WatchDesk's.
 *
 * Buddy listens only while a watch is added, or while "Add a watch" is open on the Other devices page. A connection has one
 * thread that reads and one that writes; nothing here waits on the main thread, and a watch that stops reading or answering
 * loses its connection and nothing else.
 */
final class WatchLink {
    /** Bluetooth refused to listen: asked again after this long. */
    private static final long AGAIN_MS = 2000;
    /** The phone stays awake this long after a watch said or got something. */
    private static final long AWAKE_MS = 30_000;
    /** How often a watch in front is told that the phone was locked or unlocked, when nothing else changes. */
    private static final long LOOK_MS = 2000;
    /**
     * A watch closes its connection a minute after its app left the front. One that fell asleep over it can't count, so the
     * phone does it then.
     */
    private static final long AWAY_MS = 65_000;
    /** A removed watch gets this long to hear of it. */
    private static final long BYE_MS = 2000;

    private static Context app;
    private static final WatchRules.Door door = new WatchRules.Door();
    /** The connections whose watch has proven who it is, by its id. */
    private static final Map<String, Conn> conns = new HashMap<>();
    /** Which listening is the current one; an older one's thread ends. */
    private static int round;
    private static boolean accepting;
    private static BluetoothServerSocket server;
    private static BroadcastReceiver bluetooth;
    private static volatile Adding adding;
    /** What Android cut off when it closed Buddy was looked for (WatchDesk.cutOff). */
    private static boolean looked;

    private WatchLink() {
    }

    // ------------------------------------------------------------ the watches

    /** A watch that was added. A change makes a new one. */
    static final class Watch {
        final String id, name;
        /** Its Bluetooth address when it was added: a key that turns up at another one is refused. */
        final String address;
        final long added, seen;
        /** The owner's two switches for it, both off at first. */
        final boolean screen, whileLocked;

        Watch(String id, String name, String address, long added, long seen, boolean screen, boolean whileLocked) {
            this.id = id;
            this.name = name;
            this.address = address;
            this.added = added;
            this.seen = seen;
            this.screen = screen;
            this.whileLocked = whileLocked;
        }
    }

    /** The list as it is saved, so that it isn't read again for everything a watch asks. */
    private static List<Watch> kept;

    private static SharedPreferences sp(Context c) {
        // not one of Backup's: a backup restored elsewhere mustn't bring a watch along, and its key stays here anyway
        return c.getApplicationContext().getSharedPreferences("watches", Context.MODE_PRIVATE);
    }

    static synchronized List<Watch> watches(Context c) {
        if (kept == null) {
            List<Watch> l = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(sp(c).getString("list", "[]"));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    l.add(new Watch(o.getString("id"), o.optString("name"), o.getString("address"), o.optLong("added"),
                            o.optLong("seen"), o.optBoolean("screen"), o.optBoolean("locked")));
                }
            } catch (Exception ignored) {
            }
            kept = l;
        }
        return new ArrayList<>(kept);
    }

    /** The chats that work on a task from a watch, kept for the case that Android closes Buddy meanwhile (WatchDesk.cutOff). */
    static void keep(Context c, Set<String> chats) {
        if (!sp(c).getStringSet("started", new HashSet<>()).equals(chats)) sp(c).edit().putStringSet("started", chats).apply();
    }

    /** No watch was added. */
    static boolean none(Context c) {
        return watches(c).isEmpty();
    }

    static synchronized Watch find(Context c, String id) {
        for (Watch w : watches(c)) if (w.id.equals(id)) return w;
        return null;
    }

    private static synchronized void save(Context c, List<Watch> l) {
        JSONArray a = new JSONArray();
        try {
            for (Watch w : l) a.put(new JSONObject().put("id", w.id).put("name", w.name).put("address", w.address)
                    .put("added", w.added).put("seen", w.seen).put("screen", w.screen).put("locked", w.whileLocked));
        } catch (Exception ignored) {
        }
        kept = new ArrayList<>(l);
        sp(c).edit().putString("list", a.toString()).apply();
    }

    private static synchronized void replace(Context c, Watch w) {
        List<Watch> l = watches(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(w.id)) l.set(i, w);
        save(c, l);
    }

    static synchronized void setScreen(Context c, String id, boolean on) {
        Watch w = find(c, id);
        if (w != null) replace(c, new Watch(w.id, w.name, w.address, w.added, w.seen, on, w.whileLocked));
        changed();
    }

    static synchronized void setWhileLocked(Context c, String id, boolean on) {
        Watch w = find(c, id);
        if (w != null) replace(c, new Watch(w.id, w.name, w.address, w.added, w.seen, w.screen, on));
        changed();
    }

    private static synchronized void seen(Context c, String id) {
        Watch w = find(c, id);
        long now = System.currentTimeMillis();
        if (w != null && Math.abs(now - w.seen) >= 60_000)
            replace(c, new Watch(w.id, w.name, w.address, w.added, now, w.screen, w.whileLocked));
    }

    private static String secret(String id) {
        return "watch_" + id;
    }

    /** A watch that has just proven its new key. */
    private static Watch keep(Context c, byte[] id, byte[] key, String name, String address) throws Exception {
        String n = name.isEmpty() ? c.getString(R.string.watch_unnamed) : name, unique = n;
        Secrets.put(c, secret(WatchWire.hex(id)), WatchWire.hex(key)); // (before the lock: the Keystore takes its time)
        List<Conn> old = new ArrayList<>();
        final Watch added;
        synchronized (WatchLink.class) {
            List<Watch> l = watches(c);
            for (Watch w : watches(c)) if (w.address.equals(address)) { // (it forgot this phone, or was reset: added anew)
                Secrets.remove(c, secret(w.id));
                sp(c).edit().remove("sent_" + w.id).apply();
                l.removeIf(x -> x.id.equals(w.id));
                Conn k = conns.get(w.id);
                if (k != null) old.add(k);
            }
            for (int k = 2; named(l, unique); k++) unique = n + " (" + k + ")"; // (two of a kind have the same name)
            long now = System.currentTimeMillis();
            added = new Watch(WatchWire.hex(id), unique, address, now, now, false, false);
            l.add(added);
            save(c, l);
        }
        for (Conn k : old) k.close(); // (what it had before is nobody's now)
        return added;
    }

    private static boolean named(List<Watch> l, String name) {
        for (Watch w : l) if (w.name.equals(name)) return true;
        return false;
    }

    /** The watch is out: its key first, so that from here on nothing it says counts. Main thread. */
    static void remove(Context c, String id) {
        final Conn k;
        synchronized (WatchLink.class) {
            Secrets.remove(c, secret(id));
            List<Watch> l = watches(c);
            l.removeIf(w -> w.id.equals(id));
            save(c, l);
            sp(c).edit().remove("sent_" + id).apply();
            k = conns.get(id);
        }
        if (k != null) bye(k);
        start(c);
    }

    /** The connection of a watch that was removed isn't live any more: it hears that, and nothing else. */
    private static void bye(Conn k) {
        k.box.last("{\"push\":\"removed\"}");
        later(BYE_MS, k::close);
    }

    /** What was already sent from this watch, by its numbers. */
    static WatchRules.Sent sent(Context c, String id) {
        return new WatchRules.Sent(sp(c).getString("sent_" + id, null));
    }

    /** At once and on the disk: it has to be there before the message goes. Not on the main thread. */
    static void saveSent(Context c, String id, WatchRules.Sent sent) {
        if (find(c, id) != null) sp(c).edit().putString("sent_" + id, sent.save()).commit();
    }

    // ------------------------------------------------------------ listening

    private static boolean wanted(Context c) {
        return adding != null || !watches(c).isEmpty();
    }

    /**
     * Buddy Code: its service runs while a watch that was added may come in, so not without Nearby devices. "Add a watch"
     * needs none: it is over when its page is left. The full Buddy's service runs anyway.
     */
    private static void hold(Context c) {
        if (!Edition.ON_DEMAND_SERVICE) return;
        if (!none(c) && Events.bluetoothAllowed(c)) CoreService.need(c, CoreService.Why.WATCH, "watch", c.getString(R.string.watch_why));
        else CoreService.release(c, CoreService.Why.WATCH, "watch");
    }

    /**
     * Listens, or stops, as things are now: Buddy started, a watch was added or removed, "Add a watch" opened or closed, or
     * the Nearby devices permission was given. Main thread.
     */
    static void start(Context c) {
        app = c.getApplicationContext();
        hold(app);
        if (!wanted(app)) {
            stop(); // (the last watch was removed: its connection ends by itself, see remove)
            return;
        }
        if (!looked) {
            looked = true;
            WatchDesk.cutOff(app, new HashSet<>(sp(app).getStringSet("started", new HashSet<>())));
        }
        ChatHub.get(app).addListener(WatchDesk.CHATS); // (once, however often it is added)
        if (bluetooth == null) {
            bluetooth = new BroadcastReceiver() {
                @Override
                public void onReceive(Context x, Intent i) {
                    int state = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                    if (state == BluetoothAdapter.STATE_ON) {
                        stop();
                        start(app);
                    } else if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        stop();
                        closeAll();
                    }
                }
            };
            IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            // (exported: Bluetooth's broadcasts come from the Bluetooth app, and only it may send this one)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(bluetooth, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(bluetooth, f);
        }
        if (!ready(app)) return;
        synchronized (WatchLink.class) {
            if (accepting) return;
            accepting = true;
            final int mine = ++round;
            new Thread(() -> accept(mine), "watch-accept").start();
        }
    }

    private static BluetoothAdapter adapter(Context c) {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    static boolean hasBluetooth(Context c) {
        return adapter(c) != null;
    }

    /** Is Bluetooth on, and may Buddy use it? */
    static boolean ready(Context c) {
        BluetoothAdapter a = adapter(c);
        return a != null && Events.bluetoothAllowed(c) && a.isEnabled();
    }

    private static void stop() {
        final BluetoothServerSocket s;
        synchronized (WatchLink.class) {
            round++;
            accepting = false;
            s = server;
            server = null;
        }
        if (s != null) shut(s);
    }

    private static synchronized boolean current(int mine) {
        return mine == round;
    }

    private static void accept(int mine) {
        while (current(mine)) {
            BluetoothServerSocket s = null;
            try {
                s = adapter(app).listenUsingRfcommWithServiceRecord("Buddy", Edition.WATCH_SERVICE);
                synchronized (WatchLink.class) {
                    if (mine == round) server = s;
                }
                while (current(mine)) knock(s.accept());
            } catch (IOException | RuntimeException e) {
                // Bluetooth is going off, its service restarts, or the permission was taken away: again in a moment, as
                // long as this is wanted (a Bluetooth that goes off ends this round, see start)
            }
            if (s != null) shut(s);
            if (current(mine)) SystemClock.sleep(AGAIN_MS);
        }
    }

    /** Somebody connected. Only a device the user has paired with the phone gets any further. */
    private static void knock(final BluetoothSocket s) {
        final BluetoothDevice d = s.getRemoteDevice();
        final String address = d.getAddress();
        boolean known = false;
        try {
            known = d.getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (RuntimeException ignored) { // (the permission was just taken away)
        }
        if (!known || !door.enter(address)) {
            shut(s);
            return;
        }
        awake();
        new Thread(() -> {
            Conn k = null;
            try {
                k = meet(s, address);
            } catch (Exception e) {
                // it hung up, took too long, or isn't who it says
            } finally {
                door.leave(address);
                if (k == null) shut(s);
            }
            if (k != null) serve(k);
        }, "watch-in").start();
    }

    /** Who it is, or the pairing. The connection with a watch that has proven its key; null: it was told no. */
    private static Conn meet(BluetoothSocket s, String address) throws Exception {
        ScheduledFuture<?> limit = later(WatchWire.PROVE_MS, () -> shut(s));
        try {
            WatchWire.Caller who = WatchWire.meet(s.getInputStream(), s.getOutputStream());
            if (who.pairs) {
                Adding a = adding;
                if (a == null || !a.take(s)) {
                    who.refuse(WatchWire.NO_WINDOW);
                    return null;
                }
                Conn k = null;
                try {
                    WatchWire.PhonePairing p = who.pair();
                    limit.cancel(false);
                    limit = later(WatchWire.PAIR_MS, () -> shut(s));
                    a.show(p);
                    WatchWire.Proven v = p.proven();
                    Watch w = keep(app, p.id, p.key, p.name, address);
                    try {
                        k = new Conn(w.id, s, v.accept());
                    } finally {
                        if (k == null) { // (the watch never heard that it was added)
                            final String id = w.id;
                            BuddyCore.get().runOnMain(() -> remove(app, id));
                        }
                    }
                    admit(k);
                    return k;
                } finally {
                    a.over(k != null);
                }
            }
            String id = who.id == null ? "" : WatchWire.hex(who.id);
            Watch w = find(app, id);
            String saved = w == null ? null : Secrets.get(app, secret(id));
            byte[] key = saved == null ? null : WatchWire.bytes(saved);
            if (key == null) {
                who.refuse(WatchWire.UNKNOWN);
                return null;
            }
            WatchWire.Proven v = who.prove(key);
            if (!address.equals(w.address)) {
                v.refuse(WatchWire.ADDRESS);
                return null;
            }
            Conn k = new Conn(id, s, v.accept());
            admit(k);
            return k;
        } finally {
            limit.cancel(false);
        }
    }

    /**
     * It has proven its key, so it takes the place of the connection this watch had before. If the watch was removed while it
     * did so, it only hears that.
     */
    private static void admit(Conn k) {
        final boolean known;
        final Conn old;
        synchronized (WatchLink.class) {
            known = k.live();
            old = known ? conns.put(k.id, k) : null;
        }
        if (old != null) old.close();
        if (!known) bye(k);
    }

    // ------------------------------------------------------------ a connection

    static final class Conn {
        final String id;
        private final BluetoothSocket socket;
        private final WatchWire.Link link;
        final WatchRules.Outbox box = new WatchRules.Outbox(SystemClock::elapsedRealtime);
        private volatile boolean open = true;
        /** What the watch said of itself last: the app is in front, the watch is locked, and its screen's size. */
        volatile boolean front, locked = true;
        volatile int width, height;
        /** Since when the app isn't in front, 0 while it is. */
        volatile long away = SystemClock.elapsedRealtime();
        /** The chat it has open, or null. */
        volatile String chat;
        /** What it dictates now, or null (WatchSpeech). */
        final AtomicReference<WatchSpeech> speech = new AtomicReference<>();
        /** A change of this watch waits for a yes on the phone: one at a time. And a picture is being made for it. */
        final AtomicBoolean asking = new AtomicBoolean(), looking = new AtomicBoolean();
        /** While a new chat's message waits for that yes: its number, and the request that is answered then. Under asking's lock. */
        String asksFor;
        int asksAs;
        /** Whether the phone was locked when the watch was last told. */
        volatile boolean toldLocked;
        /** The watch came to the front or opened a chat: it gets everything, also what it was sent before. */
        volatile boolean anew;

        private Conn(String id, BluetoothSocket socket, WatchWire.Link link) {
            this.id = id;
            this.socket = socket;
            this.link = link;
        }

        Context app() {
            return app;
        }

        /** The watch as it is in the list now, or null: it was removed, or this connection is over. */
        Watch watch() {
            return open ? find(app, id) : null;
        }

        boolean live() {
            return watch() != null;
        }

        /** Is there someone who may read what is sent? Nothing of the chats goes to a watch that is locked or not in front. */
        boolean looks() {
            return front && !locked && live();
        }

        /** An answer or a notice, after those that wait. A watch that lets too many wait is gone. */
        void say(JSONObject o) {
            if (!box.answer(o.toString())) close();
        }

        void picture(byte[] jpeg) {
            if (!box.answer(jpeg)) close();
        }

        void close() {
            synchronized (this) {
                if (!open) return;
                open = false;
            }
            synchronized (WatchLink.class) {
                conns.remove(id, this); // (a newer connection of this watch stays)
            }
            box.close();
            WatchSpeech s = speech.get();
            if (s != null) s.gone();
            shut(socket);
        }
    }

    private static void closeAll() {
        for (Conn k : all()) k.close();
    }

    static synchronized List<Conn> all() {
        return new ArrayList<>(conns.values());
    }

    /** The chats, a card, a switch or the phone's lock changed. Any thread, and quick when no watch is there. */
    static void changed() {
        for (Conn k : all()) k.box.changed(true, true, false);
    }

    /** Reads until the connection ends. */
    private static void serve(final Conn k) {
        new Thread(() -> write(k), "watch-out").start();
        try {
            while (k.open) {
                WatchWire.Frame f = k.link.in.read();
                awake();
                seen(app, k.id);
                if (f.kind == WatchWire.JSON) {
                    WatchDesk.handle(k, new JSONObject(f.json()));
                } else if (f.kind == WatchWire.AUDIO) {
                    WatchSpeech s = k.speech.get();
                    if (s != null) s.sound(f.data);
                }
            }
        } catch (Exception e) {
            // the watch went out of reach, or said what no watch of ours says
        } finally {
            k.close();
        }
    }

    /** Sends what waits, one thing after another; the state and the open chat as they are when their turn comes. */
    private static void write(final Conn k) {
        String state = null, chat = null;
        boolean missed = false; // Buddy was too busy to say how things are: asked again after a while
        try {
            while (true) {
                WatchRules.Outbox.Item i = k.box.take(LOOK_MS);
                long away = k.away;
                if (i.what != WatchRules.Outbox.What.ANSWER && away != 0 && SystemClock.elapsedRealtime() - away > AWAY_MS) return;
                if (k.anew) {
                    k.anew = false;
                    state = chat = null;
                }
                switch (i.what) {
                    case CLOSED: return;
                    case NONE:
                        if (missed || k.looks() && WatchDesk.phoneLocked(app) != k.toldLocked) k.box.changed(true, missed, true);
                        missed = false;
                        break;
                    case STATE: {
                        if (!k.looks()) break;
                        String s = WatchDesk.state(k);
                        missed |= s == null;
                        if (s == null || s.equals(state)) break;
                        try {
                            send(k, s);
                        } catch (WatchWire.TooBig e) { // (a question with answers as long as books: the phone has it)
                            break;
                        }
                        state = s;
                        break;
                    }
                    case CHAT: {
                        if (!k.looks() || k.chat == null) break;
                        String s = WatchDesk.chat(k, WatchRules.MESSAGES);
                        missed |= s == null;
                        if (s == null || s.isEmpty() || s.equals(chat)) break;
                        try {
                            send(k, dated(s));
                        } catch (WatchWire.TooBig e) { // (twelve long messages in a script that takes three bytes a letter)
                            s = WatchDesk.chat(k, 2);
                            if (s == null || s.isEmpty()) break;
                            send(k, dated(s));
                        }
                        chat = s;
                        break;
                    }
                    default:
                        try {
                            send(k, i.body);
                        } catch (WatchWire.TooBig e) {
                            // (nothing of it went; the watch gives up waiting for it)
                        }
                }
            }
        } catch (Exception e) {
            // the watch is gone
        } finally {
            k.close();
        }
    }

    /** With what the phone's clock says now, by which the watch knows how long a run takes. Not a part of what changed. */
    private static String dated(String chat) {
        return chat.substring(0, chat.length() - 1) + ",\"now\":" + System.currentTimeMillis() + "}";
    }

    private static void send(final Conn k, Object body) throws IOException {
        awake();
        ScheduledFuture<?> stuck = later(WatchWire.STUCK_MS, k::close);
        try {
            if (body instanceof byte[]) k.link.out.write(WatchWire.PICTURE, (byte[]) body, 0, ((byte[]) body).length);
            else k.link.out.json((String) body);
        } finally {
            stuck.cancel(false);
        }
    }

    // ------------------------------------------------------------ Add a watch

    /** How far "Add a watch" is. */
    enum Step {
        /** For a watch to connect. */
        WAITS,
        /** The code is on both screens, and the user compares. */
        CODE,
        /** Approved here: the watch waits for its own tap. */
        TAP, ADDED,
        /** The three minutes are over. */
        OVER
    }

    /**
     * "Add a watch", from the button on the Other devices page until a watch was added, the page is left or the time is up.
     * Only while it is open does Buddy talk to a watch it doesn't know. Its fields are the main thread's.
     */
    static final class Adding {
        Step step = Step.WAITS;
        String name = "", code = "";
        /** The last try came to nothing: the watch gave up, or the user said no. */
        boolean failed;
        private Runnable changed;
        private volatile BluetoothSocket socket;
        private final AtomicBoolean taken = new AtomicBoolean();
        private volatile boolean closed;
        private WatchWire.PhonePairing pairing;
        private final Runnable end = this::timeUp;

        private Adding(Runnable changed) {
            this.changed = changed;
        }

        /** One watch at a time: the code on the screen is that one's. */
        private boolean take(BluetoothSocket s) {
            if (closed || !taken.compareAndSet(false, true)) return false;
            socket = s;
            return true;
        }

        /** The page was made anew (the phone was turned): it hears of the changes from here on. Main thread. */
        void page(Runnable changed) {
            this.changed = changed;
        }

        private void show(WatchWire.PhonePairing p) {
            BuddyCore.get().runOnMain(() -> {
                if (closed) {
                    tell(p, false);
                    return;
                }
                pairing = p;
                name = p.name.isEmpty() ? app.getString(R.string.watch_unnamed) : p.name;
                code = WatchWire.shown(p.code);
                failed = false;
                step = Step.CODE;
                changed.run();
            });
        }

        private void over(boolean added) {
            BuddyCore.get().runOnMain(() -> {
                pairing = null;
                socket = null;
                taken.set(false);
                if (closed) return;
                step = added ? Step.ADDED : Step.WAITS;
                failed = !added;
                if (added || late) shutDown(added ? Step.ADDED : Step.OVER);
                changed.run();
            });
        }

        /** The user compared the codes. The watch still has to be told "Same code" on its own screen. Main thread. */
        void answer(boolean yes) {
            WatchWire.PhonePairing p = pairing;
            if (p == null || step != Step.CODE) return;
            tell(p, yes);
            if (yes) {
                step = Step.TAP;
            } else { // (somebody else may be asking: nobody gets a second try without another tap on the button)
                failed = true;
                shutDown(Step.OVER);
            }
            changed.run();
        }

        private void tell(final WatchWire.PhonePairing p, final boolean yes) {
            new Thread(() -> { // (it writes to the watch)
                try {
                    if (yes) p.approve();
                    else p.deny();
                } catch (IOException ignored) { // (its connection's own thread finds out too)
                }
            }, "watch-code").start();
        }

        private boolean late;

        /** Three minutes: no new watch from here on, but one whose code is on the screen may finish. */
        private void timeUp() {
            if (closed) return;
            if (pairing != null) {
                late = true;
                return;
            }
            failed = true;
            shutDown(Step.OVER);
            changed.run();
        }

        private void shutDown(Step last) {
            step = last;
            closed = true;
            BuddyCore.get().mainHandler().removeCallbacks(end);
            if (adding == this) adding = null;
            start(app);
        }

        /** The page was left. Main thread. */
        void close() {
            if (closed) return;
            BluetoothSocket s = socket;
            if (pairing != null && step == Step.CODE) tell(pairing, false);
            else if (s != null) shut(s); // (approved, but the watch hasn't said "Same code" yet: nothing is added)
            shutDown(Step.OVER);
        }
    }

    /** The one that is open, or null. */
    static Adding adding() {
        return adding;
    }

    /** changed: something above did (main thread). Main thread. */
    static Adding add(Context c, Runnable changed) {
        Adding a = adding;
        if (a != null) a.close();
        a = new Adding(changed);
        adding = a;
        BuddyCore.get().mainHandler().postDelayed(a.end, WatchWire.PAIR_MS);
        start(c);
        return a;
    }

    // ------------------------------------------------------------ time

    private static ScheduledThreadPoolExecutor clock;

    /** The time limits of all connections. One thread, only while there is a limit to watch. */
    private static ScheduledFuture<?> later(long ms, Runnable what) {
        synchronized (WatchLink.class) {
            if (clock == null) {
                clock = new ScheduledThreadPoolExecutor(1, r -> {
                    Thread t = new Thread(r, "watch-clock");
                    t.setDaemon(true);
                    return t;
                });
                clock.setRemoveOnCancelPolicy(true);
                clock.setKeepAliveTime(30, TimeUnit.SECONDS);
                clock.allowCoreThreadTimeOut(true);
            }
        }
        return clock.schedule(what, ms, TimeUnit.MILLISECONDS);
    }

    /** Closing a Bluetooth socket ends what waits on it, and may itself wait for Bluetooth: never on the caller's thread. */
    private static void shut(final Closeable s) {
        new Thread(() -> {
            try {
                s.close();
            } catch (IOException | RuntimeException ignored) {
            }
        }, "watch-close").start();
    }

    private static PowerManager.WakeLock wake;
    private static long wokenAt;

    /** The phone may be asleep in a pocket: awake while something goes back and forth. */
    private static synchronized void awake() {
        long now = SystemClock.elapsedRealtime();
        if (wake != null && wake.isHeld() && now - wokenAt < 1000) return; // (sound comes twelve times a second)
        if (wake == null) {
            wake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:watch");
            wake.setReferenceCounted(false);
        }
        wokenAt = now;
        wake.acquire(AWAKE_MS);
    }
}
