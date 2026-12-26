package app.buddy.assistant;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;

import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Buddy Code's way to the app that lends the phone's screen: finds it by what its service does (McpProtocol.ACTION), and
 * binds only one that is signed with a certificate it knows (Edition.TOOL_PROVIDER_CERTS), which is checked each time.
 * There is one connection at most, only while something named needs it, and it ends 5 s after the last of those. What
 * is said on it is McpWire's.
 *
 * What Android calls comes on a thread of its own that never waits, or on Android's binder threads; whoever wants an
 * answer waits in McpWire, never on the main thread.
 *
 * What stays of the pairing is a record without any secret: the app's package, the certificate that matched and its name,
 * which can't be read any more once it is uninstalled. The user's yes itself is kept by the other app.
 */
final class McpLink {
    enum State {
        /** There is no such app, and never was one that is paired. */
        NONE,
        /** Only an app that offers the same, but isn't one this app knows. */
        FOREIGN,
        /** It is installed, and not paired. */
        AVAILABLE,
        /** Paired, and its screen access is on. */
        READY,
        /** Paired, and its screen access is off. */
        OFF,
        /** Paired, and it doesn't answer. */
        UNREACHABLE,
        /** It doesn't accept this app any more. */
        REFUSED,
        /** Paired, and uninstalled since, disabled, or now signed by someone else. */
        MISSING,
        /** The versions of the two apps don't match. */
        OUTDATED
    }

    /** What a look at the other app gave. */
    static final class Look {
        final State state;
        /** The other app's name; for FOREIGN its package, as the name could say anything. Null for NONE. */
        final String label;
        /** With OUTDATED: this app is the older one. */
        final boolean thisIsOlder;
        /** The screen on which the user allows this app: to be started now, and then dialogClosed. Or null. */
        final ComponentName dialog;

        private Look(State state, String label, boolean thisIsOlder, ComponentName dialog) {
            this.state = state;
            this.label = label;
            this.thisIsOlder = thisIsOlder;
            this.dialog = dialog;
        }

        private Look(State state, String label) {
            this(state, label, false, null);
        }

        /** The same app, as it is for one that never was connected with it. */
        Look notPaired() {
            return new Look(State.AVAILABLE, label);
        }
    }

    private static final Handler THREAD = thread();
    private static final RunControl.Clock CLOCK = new RunControl.Clock() {
        @Override
        public long now() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void later(Runnable r, long ms) {
            THREAD.postDelayed(r, ms);
        }

        @Override
        public void cancel(Runnable r) {
            THREAD.removeCallbacks(r);
        }
    };
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final McpWire<McpBody> WIRE = new McpWire<>(CLOCK, McpBody::read, PairedScreen::stands, new McpWire.Hears() {
        @Override
        public void event(JSONObject e) {
            MAIN.post(() -> {
                if (McpProtocol.EVENT_MARKS_DONE.equals(e.optString("event"))) PairedScreen.marksDone(e.optString("token"), e.optString("said"));
                else CONTROL.event(e);
            });
        }

        @Override
        public void lost() {
            MAIN.post(CONTROL::lost);
        }

        @Override
        public void forgets(List<String> chats) {
            PairedScreen.toForget(chats);
        }
    });
    /** Pause and Stop, between this app and the other one. */
    static final LentControl CONTROL = new LentControl(WIRE, McpLink::pauseNote, key -> OutsideSessions.stopOutside(BuddyCore.get(), key));

    private McpLink() {
    }

    private static int pauseNote(String why) {
        return McpProtocol.WHY_TOUCH.equals(why) ? R.string.lent_paused_touch
                : McpProtocol.WHY_CALL.equals(why) ? R.string.lent_paused_call : R.string.lent_paused;
    }

    private static Handler thread() {
        HandlerThread t = new HandlerThread("screen-link");
        t.start();
        return new Handler(t.getLooper());
    }

    // ------------------------------------------------------------------ the other app

    /** An app whose certificate is known. */
    private static final class Provider {
        final ComponentName service;
        final int uid;
        final String digest, label;

        Provider(ComponentName service, int uid, String digest, String label) {
            this.service = service;
            this.uid = uid;
            this.digest = digest;
            this.label = label;
        }

        String pkg() {
            return service.getPackageName();
        }
    }

    /** What is installed: the known app, or null; and the package of one that isn't known, or null. */
    private static final class Installed {
        Provider known;
        String foreign;
    }

    /**
     * Asks Android anew each time, as an app can be replaced. A known app counts whatever else is installed. pkg: only
     * this one (that of the record), or null for any.
     */
    private static Installed installed(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        Map<String, ServiceInfo> offers = new HashMap<>();
        Set<String> several = new HashSet<>();
        List<ResolveInfo> found = pm.queryIntentServices(new Intent(McpProtocol.ACTION), 0);
        for (ResolveInfo r : found) {
            ServiceInfo s = r.serviceInfo;
            if (s == null || !s.exported || s.packageName.equals(c.getPackageName())) continue;
            if (offers.put(s.packageName, s) != null) several.add(s.packageName);
        }
        Installed out = new Installed();
        for (ServiceInfo s : offers.values()) {
            // (with two such services it can't be told which one is meant)
            String digest = several.contains(s.packageName) ? null : knownDigest(pm, s.packageName);
            if (digest == null) {
                if (out.foreign == null || s.packageName.compareTo(out.foreign) < 0) out.foreign = s.packageName;
            } else if (pkg == null ? out.known == null || s.packageName.compareTo(out.known.pkg()) < 0 : pkg.equals(s.packageName)) {
                out.known = new Provider(new ComponentName(s.packageName, s.name), s.applicationInfo.uid, digest,
                        String.valueOf(pm.getApplicationLabel(s.applicationInfo)));
            }
        }
        return out;
    }

    /** The one of the known certificates that the app is or was signed with; null: none. */
    private static String knownDigest(PackageManager pm, String pkg) {
        for (String digest : Edition.TOOL_PROVIDER_CERTS) {
            byte[] sha256 = CallerRules.bytes(digest);
            if (sha256 != null && pm.hasSigningCertificate(pkg, sha256, PackageManager.CERT_INPUT_SHA256)) return digest;
        }
        return null;
    }

    /** What opens the other app, if it still is a known one; or null. */
    static Intent opens(Context c) {
        Provider p = installed(c, record(c)).known;
        return p == null ? null : c.getPackageManager().getLaunchIntentForPackage(p.pkg());
    }

    /** The start of the certificate this copy of the app is signed with, as the other app shows it too. */
    static String ownCertificate(Context c) {
        try {
            Signature[] by = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo.getApkContentsSigners();
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(by[0].toByteArray())) hex.append(String.format("%02x", b));
            return CallerRules.brief(hex.toString());
        } catch (Exception e) { // (the app's own package is always there)
            return "?";
        }
    }

    // ------------------------------------------------------------------ the record

    // the names of the settings: BackupKeys.OWN has them too, so that no backup takes them along
    private static final String PKG = "tool_provider", CERT = "tool_provider_cert", LABEL = "tool_provider_label";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("buddy", Context.MODE_PRIVATE);
    }

    /** The package of the app this one is paired with, or null. */
    private static String record(Context c) {
        return prefs(c).getString(PKG, null);
    }

    static boolean paired(Context c) {
        return record(c) != null;
    }

    private static void keep(Context c, Provider p) {
        prefs(c).edit().putString(PKG, p.pkg()).putString(CERT, p.digest).putString(LABEL, p.label).apply();
    }

    // ------------------------------------------------------------------ what the page and the check ask (not on the main thread)

    /** How things stand. Without a pairing it only looks what is installed; with one it asks the other app, for 5 s at most. */
    static Look look(Context c) throws InterruptedException {
        String pkg = record(c);
        Installed i = installed(c, pkg);
        if (i.known == null) {
            if (pkg != null) {
                PairedScreen.stands(McpWire.How.MISSING);
                return new Look(State.MISSING, label(c));
            }
            return i.foreign != null ? new Look(State.FOREIGN, i.foreign) : new Look(State.NONE, null);
        }
        if (pkg == null) return new Look(State.AVAILABLE, i.known.label);
        String why = "look " + Thread.currentThread().getId();
        WIRE.hold(why);
        try {
            return outcome(connection(c, i.known, false, false));
        } finally {
            WIRE.release(why);
        }
    }

    /** What a pairing holds the connection for, until its dialog is closed. */
    private static final String PAIRING = "pairing";

    /**
     * The user wants to connect. The other app may know this one already, and then the record is written at once. Else the
     * answer names its dialog: whoever starts that calls dialogClosed after it, or letGoOfPairing when that can't be.
     */
    static Look connect(Context c) throws InterruptedException {
        return pair(c, true);
    }

    /** The dialog is closed: asks the other app what the user said there. */
    static Look dialogClosed(Context c) throws InterruptedException {
        return pair(c, false);
    }

    private static Look pair(Context c, boolean ask) throws InterruptedException {
        Provider p = installed(c, record(c)).known;
        // (a record of an app that is gone doesn't keep another one out)
        if (p == null) p = installed(c, null).known;
        if (p == null) return look(c);
        WIRE.hold(PAIRING);
        Look l = null;
        try {
            l = outcome(connection(c, p, ask, true));
            if (l.state == State.READY || l.state == State.OFF) {
                keep(c, p);
                PairedScreen.follow(c);
            }
            return l;
        } finally {
            if (l == null || l.dialog == null) letGoOfPairing();
        }
    }

    static void letGoOfPairing() {
        WIRE.release(PAIRING);
    }

    /** Forgets the pairing, now; the other app is told if it answers. Any thread. */
    static void unpair(Context c) {
        Context app = c.getApplicationContext();
        String pkg = record(app);
        prefs(app).edit().remove(PKG).remove(CERT).remove(LABEL).apply();
        if (pkg == null) return;
        PairedScreen.follow(app);
        String why = "unpair";
        WIRE.hold(why);
        new Thread(() -> {
            try {
                Provider p = installed(app, pkg).known;
                if (p == null) return;
                McpWire<McpBody>.Conn k = connection(app, p, false, false);
                if (!k.awaitWelcome() || !k.paired()) return;
                synchronized (WIRE.lock) {
                    // (unless the user has connected the two again meanwhile)
                    if (k.over || record(app) != null) return;
                    k.tell(McpWire.tell(McpProtocol.TELL_UNPAIR));
                }
                k.end(McpWire.Why.DONE); // (a new HELLO must not meet a line that is about to go)
            } catch (InterruptedException ignored) {
            } finally {
                WIRE.release(why);
            }
        }, "screen-unpair").start();
    }

    /** Waits for WELCOME and says what it means. */
    private static Look outcome(McpWire<McpBody>.Conn k) throws InterruptedException {
        Provider p = ((Bound) k.of).provider;
        if (!k.awaitWelcome()) return new Look(State.UNREACHABLE, p.label);
        McpWire.Welcome w = k.welcome;
        if (w.paired()) return new Look(k.refused ? State.REFUSED : k.access ? State.READY : State.OFF, p.label);
        if (McpProtocol.OUTDATED.equals(w.state)) return new Look(State.OUTDATED, p.label, w.thisIsOlder, null);
        // (by component, so nothing but a screen of the app that was checked can open)
        return new Look(State.REFUSED, p.label, false, w.dialog == null ? null : new ComponentName(p.pkg(), w.dialog));
    }

    /** Has PairedScreen.stands hear what the connection there is knows already. Doesn't wait. */
    static void sayAgain() {
        WIRE.sayAgain();
    }

    // ------------------------------------------------------------------ calls

    /** The paired app's name. */
    static String label(Context c) {
        return prefs(c).getString(LABEL, record(c));
    }

    /**
     * Has the paired app do something (not on the main thread): see McpWire.call. deadline: elapsedRealtime. While there
     * is a connection it is used as it is: it ends when the other app is replaced, and a new one is checked again.
     */
    static McpWire.Answer call(Context c, String method, JSONObject params, boolean access, long deadline, Supplier<String> stopped)
            throws InterruptedException {
        return WIRE.call(way(c), method, params, access, deadline, stopped);
    }

    /** The same for a tool, whose risky steps wait for decides. */
    static McpWire.Answer tool(Context c, JSONObject params, long deadline, Supplier<String> stopped, McpWire.Decides decides) throws Exception {
        return WIRE.call(way(c), McpProtocol.TOOLS_CALL, params, true, deadline, stopped, decides);
    }

    /** A card is about to show, and is gone: see McpWire. */
    static boolean cardComing() throws InterruptedException {
        return WIRE.cardComing();
    }

    static void cardGone() {
        WIRE.cardGone();
    }

    /** The connection is needed for this until release. */
    static void hold(String why) {
        WIRE.hold(why);
    }

    static void release(String why) {
        WIRE.release(why);
    }

    static void unhighlight(String token) {
        WIRE.unhighlight(token);
    }

    /** Chats that an earlier process deleted, and the other app hasn't heard of yet: the next connection begins with them. */
    static void forgetLater(List<String> chats) {
        WIRE.forget(chats);
    }

    /** A connection for what is to be forgotten is being made (guarded by the class). */
    private static boolean forgetting;

    /** This chat was deleted: the other app is told now, on a connection made for that if there is none. Any thread. */
    static void forget(Context c, String chat) {
        if (WIRE.forget(Collections.singletonList(chat))) return;
        synchronized (McpLink.class) {
            if (forgetting) return; // (it takes this one along)
            forgetting = true;
        }
        String why = "forget";
        WIRE.hold(why);
        new Thread(() -> {
            try {
                McpWire<McpBody>.Conn k = way(c).connection();
                if (k != null) k.awaitWelcome(); // (after which they have been told; else they wait for the next one)
            } catch (InterruptedException ignored) { // (nobody interrupts it)
            } finally {
                synchronized (McpLink.class) {
                    forgetting = false;
                }
                WIRE.release(why);
            }
        }, "screen-forget").start();
    }

    private static McpWire.Way<McpBody> way(Context c) {
        String label = label(c);
        return new McpWire.Way<McpBody>() {
            @Override
            public McpWire<McpBody>.Conn connection() {
                String pkg = record(c);
                synchronized (WIRE.lock) {
                    McpWire<McpBody>.Conn k = WIRE.current();
                    if (k != null && ((Bound) k.of).provider.pkg().equals(pkg)) return k;
                }
                Provider p = pkg == null ? null : installed(c, pkg).known;
                if (p != null) return McpLink.connection(c, p, false, false);
                PairedScreen.stands(McpWire.How.MISSING);
                return null;
            }

            @Override
            public String label() {
                return label;
            }
        };
    }

    // ------------------------------------------------------------------ the connection

    /**
     * The one connection there is, or a new one, which may still wait for its WELCOME. pair: the user wants to connect.
     * anew: ask again what the user said, unless the other app has said yes on the one there is.
     */
    private static McpWire<McpBody>.Conn connection(Context c, Provider p, boolean pair, boolean anew) {
        McpWire<McpBody>.Conn old;
        Bound b;
        synchronized (WIRE.lock) {
            old = WIRE.current();
            if (old != null && ((Bound) old.of).to(p) && (!anew || old.paired())) return old;
            b = new Bound(c.getApplicationContext(), p);
            b.conn = WIRE.open(b, pair);
        }
        b.bind();
        if (old != null) old.end(McpWire.Why.DONE); // (after the new one, so that the other app keeps running in between)
        return b.conn;
    }

    /** What Android holds of a connection: the bind, and the notice of the other app's death. */
    private static final class Bound implements ServiceConnection, McpWire.Binding {
        private final Context app;
        final Provider provider;
        /** Set right after this is made, before anything can call it. */
        McpWire<McpBody>.Conn conn;
        private final Ear ear = new Ear(this);
        private final IBinder.DeathRecipient death = () -> conn.end(McpWire.Why.DIED);
        // guarded by this
        private boolean bound, closed;
        private IBinder far;

        Bound(Context app, Provider provider) {
            this.app = app;
            this.provider = provider;
        }

        boolean to(Provider p) {
            return p.uid == provider.uid && p.service.equals(provider.service);
        }

        void bind() {
            boolean ok = false;
            try {
                ok = app.bindService(new Intent(McpProtocol.ACTION).setComponent(provider.service), Context.BIND_AUTO_CREATE,
                        THREAD::post, this);
            } catch (RuntimeException ignored) { // (the phone doesn't let it be bound)
            }
            boolean gone;
            synchronized (this) {
                bound = true; // (Android wants it unbound also after a no)
                gone = closed;
            }
            if (gone) unbind();
            else if (!ok) conn.end(McpWire.Why.DONE);
        }

        private void unbind() {
            try {
                app.unbindService(this);
            } catch (IllegalArgumentException ignored) { // (it never was)
            }
        }

        @Override
        public void close() {
            boolean unbind;
            synchronized (this) {
                closed = true;
                unbind = bound;
                try {
                    if (far != null) far.unlinkToDeath(death, 0);
                } catch (RuntimeException ignored) { // (it is dead)
                }
            }
            if (unbind) unbind();
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            // looked up once more: between the look and the bind the app could have been replaced by another
            Provider now = installed(app, provider.pkg()).known;
            if (now == null || !to(now)) conn.end(McpWire.Why.DONE);
            else conn.bound(new McpBinder.Out(service, McpProtocol.DOOR, ear));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            conn.end(McpWire.Why.DIED);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            conn.end(McpWire.Why.DIED);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            conn.end(McpWire.Why.DONE);
        }

        /** WELCOME, on a binder thread. to: the line, which comes only with a yes. */
        void welcomed(McpWire.Welcome w, IBinder to) {
            boolean line = w != null && w.paired() && to != null;
            if (line) {
                synchronized (this) {
                    if (closed || far != null) return;
                    try {
                        to.linkToDeath(death, 0);
                        far = to;
                    } catch (RemoteException e) { // (dead already; onServiceDisconnected follows)
                        return;
                    }
                }
            }
            conn.welcomed(w, line ? new McpBinder.Out(to, McpProtocol.LINE, null) : null);
        }
    }

    /** What the other app sends its answers and events to: only that app, and only while its connection lasts. */
    private static final class Ear extends McpBinder {
        private final Bound of;

        Ear(Bound of) {
            super(McpProtocol.EAR, McpProtocol.MAX_ANSWER);
            this.of = of;
        }

        @Override
        boolean takes(int uid) {
            return uid == of.provider.uid && !of.conn.over;
        }

        @Override
        void got(int code, long id, McpBody body, IBinder with) {
            if (code == McpProtocol.ANSWER || code == McpProtocol.RISK) {
                of.conn.came(code, id, body);
                return;
            }
            byte[] small = body.inline(); // (neither of the others needs more than fits in the message)
            body.close();
            if (code == McpProtocol.WELCOME) of.welcomed(McpWire.welcome(small), with);
            else if (code == McpProtocol.EVENT) of.conn.event(McpWire.event(small));
        }
    }
}
