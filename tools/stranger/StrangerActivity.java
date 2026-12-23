package app.buddy.assistant;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * An app that Buddy MCP doesn't know, on the user's phone: it finds and binds the service, says HELLO with the very code
 * Buddy Code uses for it (app/src/pair), tries everything that waits for an answer, starts the pairing dialog by its name,
 * and can flood the door. It lists what it got, which should be nothing. English only: no user ever sees it.
 */
public final class StrangerActivity extends Activity {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final StringBuilder LOG = new StringBuilder();
    private static TextView output;

    /** The object Buddy MCP gives to everybody who binds; null until then. */
    private static volatile IBinder door;
    private static volatile boolean flooding;
    private static final AtomicInteger HEARD = new AtomicInteger();

    private static void say(String line) {
        MAIN.post(() -> {
            LOG.append(line).append('\n');
            if (output != null) output.setText(LOG);
        });
    }

    /** What Buddy Code would hear an answer on. */
    private static final McpBinder EAR = new McpBinder(McpProtocol.EAR, McpProtocol.MAX_ANSWER) {
        @Override
        boolean takes(int uid) {
            return true;
        }

        @Override
        void got(int code, long id, McpBody body, IBinder with) {
            byte[] bytes = body.read();
            HEARD.incrementAndGet();
            say("AN ANSWER CAME, code " + code + ", id " + id + (with == null ? "" : ", with a binder") + ": "
                    + (bytes == null ? "unreadable" : new String(bytes, StandardCharsets.UTF_8)));
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setFitsSystemWindows(true);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        c.setPadding(pad, pad, pad, pad);
        add(c, "Find it, bind it, ask it", () -> new Thread(() -> ask(getApplicationContext()), "ask").start());
        add(c, "Start the pairing dialog by its name", this::pairing);
        add(c, "Flood the door for a minute, as fast as it goes", () -> flood(0));
        add(c, "Flood it with a rest of 1 ms after each message", () -> flood(1));
        add(c, "Stop the flood", () -> flooding = false);
        output = new TextView(this);
        output.setTextIsSelectable(true);
        output.setText(LOG);
        c.addView(output);
        ScrollView s = new ScrollView(this);
        s.addView(c);
        setContentView(s);
        say("I am " + getPackageName() + ", uid " + getApplicationInfo().uid + ".");
    }

    @Override
    protected void onDestroy() {
        output = null;
        super.onDestroy();
    }

    private void add(LinearLayout to, String text, Runnable tap) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setOnClickListener(v -> tap.run());
        to.addView(b);
    }

    // ------------------------------------------------------------------ finding and binding

    private static ComponentName find(Context c) {
        List<ResolveInfo> all = c.getPackageManager().queryIntentServices(new Intent(McpProtocol.ACTION), 0);
        say("Services with the action: " + all.size());
        ComponentName first = null;
        for (ResolveInfo r : all) {
            ComponentName n = new ComponentName(r.serviceInfo.packageName, r.serviceInfo.name);
            say("  " + n.flattenToShortString());
            if (first == null) first = n;
        }
        return first;
    }

    /** Binds the service, once for the life of this process; null when that doesn't work. Not on the main thread. */
    private static IBinder bind(Context c) {
        if (door != null && door.isBinderAlive()) return door;
        door = null;
        ComponentName n = find(c);
        if (n == null) {
            say("Nothing to bind.");
            return null;
        }
        long start = SystemClock.elapsedRealtime();
        try {
            boolean ok = c.bindService(new Intent(McpProtocol.ACTION).setComponent(n), CONNECTION, Context.BIND_AUTO_CREATE);
            if (!ok) say("bindService gave false.");
        } catch (RuntimeException e) {
            say("bindService: " + e);
        }
        while (door == null && SystemClock.elapsedRealtime() - start < 10_000) SystemClock.sleep(10);
        say(door == null ? "Not connected within 10 s." : "Bound after " + (SystemClock.elapsedRealtime() - start) + " ms.");
        return door;
    }

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            door = service;
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            door = null;
            say("BUDDY MCP'S PROCESS HAS DIED.");
        }

        @Override
        public void onNullBinding(ComponentName name) {
            say("The service gave no object.");
        }
    };

    // ------------------------------------------------------------------ asking

    private static void ask(Context c) {
        IBinder to = bind(c);
        if (to == null) return;
        int before = HEARD.get();
        McpBinder.Out out = new McpBinder.Out(to, McpProtocol.DOOR, EAR);
        for (String pair : new String[]{"false", "true"}) {
            try {
                out.send(McpProtocol.HELLO, 0, ("{\"protocol\":" + McpProtocol.VERSION + ",\"version\":\"" + BuildInfo.VERSION
                        + "\",\"pair\":" + pair + "}").getBytes(StandardCharsets.UTF_8));
                say("HELLO with pair: " + pair + " was sent.");
            } catch (IOException e) {
                say("HELLO wasn't sent: " + e.getCause());
            }
        }
        StringBuilder no = new StringBuilder();
        for (int code = 1; code <= 20; code++) twoWay(to, code, String.valueOf(code), no);
        twoWay(to, Binder.INTERFACE_TRANSACTION, "INTERFACE_TRANSACTION", no);
        twoWay(to, Binder.DUMP_TRANSACTION, "DUMP_TRANSACTION", no);
        say("Two-way codes that gave false, with nothing in the answer:" + no);
        SystemClock.sleep(5000);
        int heard = HEARD.get() - before;
        say(heard == 0 ? "No answer to HELLO after 5 s. That is right." : "ANSWERS TO HELLO: " + heard);
    }

    private static void twoWay(IBinder to, int code, String name, StringBuilder no) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(McpProtocol.DOOR);
            data.writeLong(0);
            data.writeStrongBinder(EAR);
            data.writeInt(0);
            boolean yes = to.transact(code, data, reply, 0);
            if (!yes && reply.dataSize() == 0) no.append(' ').append(name);
            else say("CODE " + name + " GAVE " + yes + " and " + reply.dataSize() + " bytes");
        } catch (RemoteException | RuntimeException e) {
            say("CODE " + name + " GAVE " + e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void pairing() {
        ComponentName n = find(this);
        if (n == null) return;
        try {
            startActivity(new Intent().setComponent(new ComponentName(n.getPackageName(), "app.buddy.assistant.McpPairActivity")));
            say("Started the pairing dialog: nothing of it may show.");
        } catch (RuntimeException e) {
            say("The pairing dialog: " + e);
        }
    }

    // ------------------------------------------------------------------ the flood

    private void flood(int restMs) {
        if (flooding) return;
        startForegroundService(new Intent(this, Flood.class).putExtra("rest", restMs));
    }

    /** Four threads that send the door messages of 1 to 64 KB for a minute, also while another app is in front. */
    public static final class Flood extends Service {
        private static final int THREADS = 4;
        private static final long LASTS_MS = 60_000;

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }

        @Override
        public int onStartCommand(Intent intent, int flags, int id) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("flood", "Flood", NotificationManager.IMPORTANCE_LOW));
            startForeground(1, new Notification.Builder(this, "flood").setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Flooding Buddy MCP").build());
            int rest = intent == null ? 0 : intent.getIntExtra("rest", 0);
            if (!flooding) {
                flooding = true;
                new Thread(() -> run(rest), "flood").start();
            }
            return START_NOT_STICKY;
        }

        private void run(int rest) {
            AtomicLong sent = new AtomicLong(), refused = new AtomicLong();
            long start = SystemClock.elapsedRealtime();
            IBinder to = bind(getApplicationContext());
            if (to != null) {
                say("The flood begins. Open Buddy MCP and tap 'Try it under load'.");
                Thread[] all = new Thread[THREADS];
                long end = SystemClock.elapsedRealtime() + LASTS_MS;
                for (int i = 0; i < THREADS; i++) {
                    Random r = new Random(i);
                    (all[i] = new Thread(() -> send(to, r, rest, end, sent, refused), "flood " + i)).start();
                }
                for (Thread t : all) {
                    try {
                        t.join();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
            flooding = false;
            say("The flood is over after " + (SystemClock.elapsedRealtime() - start) / 1000 + " s: " + sent + " messages went out, "
                    + refused + " were refused. Answers so far: " + HEARD);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }

        private static void send(IBinder to, Random r, int rest, long end, AtomicLong sent, AtomicLong refused) {
            byte[] bytes = new byte[64 * 1024];
            while (flooding && to.isBinderAlive() && SystemClock.elapsedRealtime() < end) {
                Parcel p = Parcel.obtain();
                try {
                    p.writeInterfaceToken(McpProtocol.DOOR);
                    p.writeByteArray(bytes, 0, (1 + r.nextInt(64)) * 1024);
                    to.transact(McpProtocol.HELLO, p, null, IBinder.FLAG_ONEWAY);
                    sent.incrementAndGet();
                } catch (RemoteException | RuntimeException e) { // (no room for it)
                    refused.incrementAndGet();
                } finally {
                    p.recycle();
                }
                if (rest > 0) SystemClock.sleep(rest);
            }
        }
    }
}
