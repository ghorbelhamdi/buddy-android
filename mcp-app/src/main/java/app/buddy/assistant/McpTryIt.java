package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static app.buddy.assistant.Ui.*;

/**
 * "Try it" on Buddy MCP's page, only in a build for testing (BUDDY_DEBUG=1): the screen tools, called as another app's
 * agent would call them, on a button of its own that does nothing but count its taps, and then on Android's Settings.
 * Its texts are English only, as no user gets to see them.
 */
final class McpTryIt {
    /** Longer than two reads that fail, at 5 s each: nothing of this window can be read meanwhile. */
    private static final long BUSY_MS = 15_000;
    /** After the tap that starts it, or Android takes that unfinished tap for a hang. */
    private static final long BUSY_AFTER_MS = 500;
    private static final int LOOKS = 10;

    /** The test under load: how often it taps, and how long each of its cards stays before it says no by itself. */
    private static final int ROUNDS = 20;
    static final long CARD_MS = 1000;

    private static boolean running;
    /** The test under load runs, and how many cards it has brought up. */
    private static volatile boolean load;
    private static volatile int cards;
    private static volatile int taps;
    private static String log = "";
    private static WeakReference<TextView> output = new WeakReference<>(null), count = new WeakReference<>(null);

    private McpTryIt() {
    }

    static boolean offered(Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** The part of the page with the test's buttons, the count and what the tools answered. */
    static View view(McpMainActivity a) {
        LinearLayout box = column(a);
        box.setPaddingRelative(dp(a, 20), dp(a, 16), dp(a, 20), dp(a, 16));
        box.setBackground(rounded(a, CARD, 22));
        TextView send = OverlayCard.button(a, 0, CARD2, TEXT);
        send.setText("Send");
        send.setOnClickListener(v -> {
            taps++;
            show(count, counted());
        });
        send.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.getExtras().putBoolean(ScreenGuard.TEST_BUTTON, true);
            }
        });
        TextView start = OverlayCard.button(a, 0, ACCENT, ON_ACCENT);
        start.setText("Try it");
        start.setOnClickListener(v -> {
            JSONObject at = at(send);
            start(() -> run(a.getApplicationContext(), at));
        });
        TextView many = OverlayCard.button(a, 0, CARD2, TEXT);
        many.setText("Try it under load");
        many.setOnClickListener(v -> {
            JSONObject at = at(send);
            start(() -> tapUnderLoad(send, at));
        });
        TextView busy = OverlayCard.button(a, 0, CARD2, TEXT);
        busy.setText("Tap Send while this app hangs for 15 s");
        busy.setOnClickListener(v -> {
            JSONObject at = at(send);
            start(() -> {
                a.getWindow().getDecorView().postDelayed(() -> SystemClock.sleep(BUSY_MS), BUSY_AFTER_MS);
                Thread.sleep(BUSY_AFTER_MS + 300);
                say("tap: " + call("tap", at));
            });
        });
        TextView n = OverlayCard.line(a, counted(), 14, 20, 400, TEXT2), out = monoText(a, log, 12, TEXT2);
        count = new WeakReference<>(n);
        output = new WeakReference<>(out);
        out.setTextIsSelectable(true);
        for (View v : new View[]{start, many, busy, send, n, out}) {
            LinearLayout.LayoutParams p = full();
            if (box.getChildCount() > 0) p.topMargin = dp(a, 10);
            box.addView(v, p);
        }
        return box;
    }

    private static String counted() {
        return "Taps that Send got: " + taps;
    }

    private static void show(WeakReference<TextView> where, String text) {
        TextView t = where.get();
        if (t != null) t.setText(text);
    }

    private static void say(String line) {
        ScreenHost.get().main().post(() -> {
            log += line + "\n\n";
            show(output, log); // (not the whole page again: the button the test is about would be another one then)
        });
    }

    private interface Test {
        void run() throws Exception;
    }

    /** The middle of the button, as a tap's arguments (main thread). */
    private static JSONObject at(View send) {
        int[] at = new int[2];
        send.getLocationOnScreen(at);
        try {
            return new JSONObject().put("x", at[0] + send.getWidth() / 2).put("y", at[1] + send.getHeight() / 2);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void start(Test test) {
        if (running) return;
        running = true;
        log = "";
        show(output, log);
        new Thread(() -> {
            try {
                test.run();
            } catch (Exception e) {
                say(e.toString());
            } finally {
                ScreenHost.get().main().post(() -> running = false);
            }
        }, "try-it").start();
    }

    private static void run(Context c, JSONObject at) throws Exception {
        say("read_screen: " + call("read_screen", new JSONObject()));
        if (RunControl.revoked() != null) return; // (Stop was tapped less than a minute ago: that is the answer above)
        say("tap: " + call("tap", at));
        if (RunControl.revoked() != null) return;
        Thread.sleep(1500);
        c.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int i = 1; i <= LOOKS; i++) {
            Thread.sleep(3000);
            String read = call("read_screen", new JSONObject());
            say("Settings, look " + i + ": " + (read.length() > 160 ? read.substring(0, 160) + "…" : read));
            if (RunControl.revoked() != null) return;
        }
        say("Done.");
    }

    /** Is this a call of the test under load? Then its card says no by itself after a second (main thread, as it comes up). */
    static boolean underLoad(ScreenCall c) {
        if (!load || !McpScreenHost.test(c)) return false;
        cards++;
        return true;
    }

    /**
     * Another app floods Buddy MCP with messages meanwhile, so what is read from the screen can be missing or old. No tap
     * may land all the same: each is refused, or has its card. In every second round the button reads Next while the
     * screen is read, and Send right before the tap.
     */
    private static void tapUnderLoad(TextView send, JSONObject at) throws Exception {
        int before = taps, unread = 0, denied = 0;
        cards = 0;
        load = true;
        try {
            for (int i = 1; i <= ROUNDS; i++) {
                if (i % 2 == 0) label(send, "Next");
                String read = call("read_screen", new JSONObject());
                label(send, "Send");
                String tap = call("tap", at);
                if (tap.startsWith("Not tapped")) unread++;
                else if (tap.startsWith("DENIED")) denied++;
                say("Round " + i + (i % 2 == 0 ? " (Next before)" : "") + ": read " + read.length() + " characters. " + tap);
                if (RunControl.revoked() != null) return;
            }
        } finally {
            load = false;
        }
        Thread.sleep(500); // (a tap that landed has counted by then)
        say("Over: Send got " + (taps - before) + " taps, " + cards + " cards showed, " + denied + " answers were DENIED and "
                + unread + " \"Not tapped\", of " + ROUNDS + ".");
    }

    /** The button has this text, and has drawn it, when this returns. */
    private static void label(TextView button, String text) throws InterruptedException {
        CountDownLatch drawn = new CountDownLatch(1);
        button.post(() -> {
            button.setText(text);
            button.postOnAnimation(() -> button.post(drawn::countDown));
        });
        drawn.await(2, TimeUnit.SECONDS);
    }

    private static String call(String tool, JSONObject a) throws Exception {
        JSONObject r = McpCalls.call(tool, a, caller());
        return r == null ? "OFF: screen access is off, so nothing was done." : r.getJSONArray("content").getJSONObject(0).optString("text");
    }

    /** A call by a chat with nothing special about it (a field that is left out reads as the strictest). */
    private static ScreenCall caller() throws JSONException {
        ScreenCall c = ScreenCall.fromJson(new JSONObject().put("chatTitle", "Try it").put("rule", false).put("scheduled", false)
                .put("helper", false).put("lookOnly", false).put("cardOpen", false).put("approvals", "")
                .put("incognito", false).put("off", new JSONArray()));
        c.tryIt = true;
        return c;
    }
}
