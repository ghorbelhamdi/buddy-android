package app.buddy.assistant;

import static app.buddy.assistant.Ui.*;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Settings → Tools and connections, and Check Buddy: the app that lends the phone's screen to this one's agents
 * (McpLink), with its state, Connect and Remove pairing. There is no row while no such app is installed or paired.
 * Everything here runs on the main thread, but for the looks at the other app, which can take 5 s.
 */
final class ScreenAppRow {
    /** The dialog in which the other app asks the user (SetupActivity's own code is 1). */
    private static final int REQ_PAIR = 2;

    /** The page the row is on. */
    private static WeakReference<SetupActivity> page = new WeakReference<>(null);
    /** The page came to the front after the last look: how things stand is asked again. */
    private static boolean stale;
    /** The last look, also shown while the next one is under way; null: none yet. */
    private static McpLink.Look last;
    private static boolean connecting;
    /** Why Connect didn't work, instead of the state; or null. */
    private static String note;
    /** Raised with each look and each Connect: what an earlier one finds doesn't count any more. */
    private static int turn;

    private ScreenAppRow() {
    }

    // ------------------------------------------------------------------ the row

    /** Into the card, after a line. Called each time the page is drawn. */
    static void add(SetupActivity a, LinearLayout card) {
        on(a);
        if (stale && !connecting) lookAgain(a);
        McpLink.Look l = last;
        if (l == null && !McpLink.paired(a) || l != null && l.state == McpLink.State.NONE) return;
        View line = new View(a);
        line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = inset(a);
        lp.height = dp(a, 1);
        card.addView(line, lp);
        card.addView(protect(row(a, l)), full());
        if (McpLink.paired(a)) card.addView(protect(switchRow(a, a.getString(R.string.screen_app_outside),
                a.getString(R.string.screen_app_outside_info, McpLink.label(a)), Prefs.outsideScreen(a),
                on -> Prefs.setOutsideScreen(a, on))), full());
    }

    private static View row(SetupActivity a, McpLink.Look l) {
        LinearLayout all = column(a);
        all.setPaddingRelative(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10));
        all.setBackgroundResource(ripple(a, false));
        LinearLayout r = Ui.row(a);
        FrameLayout ic = new FrameLayout(a);
        ic.setBackground(rounded(a, CARD2, 12));
        ic.addView(icon(a, R.drawable.ms_smartphone, MUTED, 22), new FrameLayout.LayoutParams(dp(a, 22), dp(a, 22), Gravity.CENTER));
        r.addView(ic, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));
        LinearLayout t = column(a);
        t.setPaddingRelative(dp(a, 12), 0, dp(a, 8), 0);
        t.addView(title(a, l == null ? a.getString(R.string.screen_app_title) : l.label, 15));
        boolean plain = l == null || connecting;
        boolean calm = plain || note == null && (l.state == McpLink.State.AVAILABLE || l.state == McpLink.State.FOREIGN);
        boolean good = !plain && note == null && l.state == McpLink.State.READY;
        t.addView(text(a, l == null ? a.getString(R.string.check_running) : connecting ? a.getString(R.string.live_connecting)
                : note != null ? note : says(a, l), 13, good ? OK : calm ? MUTED : ERR), below(a, 2));
        r.addView(t, weight1());
        all.addView(r, full());
        if (plain) return all;

        switch (l.state) {
            case AVAILABLE:
                Button connect = outlinedButton(a, a.getString(R.string.screen_app_connect), ACCENT_TEXT);
                connect.setOnClickListener(v -> connect(a));
                r.addView(connect);
                all.setOnClickListener(v -> connect(a));
                break;
            case READY:
                r.addView(icon(a, R.drawable.ms_chevron_right, MUTED, 22));
                all.setOnClickListener(v -> open(a));
                buttons(a, all, 0, null);
                break;
            case OFF:
            case UNREACHABLE:
                all.setOnClickListener(v -> open(a));
                buttons(a, all, R.string.conn_open, () -> open(a));
                break;
            case REFUSED:
                all.setOnClickListener(v -> connect(a));
                buttons(a, all, R.string.screen_app_again, () -> connect(a));
                break;
            case MISSING:
                buttons(a, all, 0, null);
                break;
            case OUTDATED:
                if (McpLink.paired(a)) buttons(a, all, 0, null);
                break;
            default: // FOREIGN: nothing to do with it
        }
        return all;
    }

    /** What to do now (0: nothing), and Remove pairing, which every pairing has. */
    private static void buttons(SetupActivity a, LinearLayout all, int label, Runnable what) {
        LinearLayout b = Ui.row(a);
        if (label != 0) {
            Button first = outlinedButton(a, a.getString(label), ACCENT_TEXT);
            first.setSingleLine(false);
            first.setOnClickListener(v -> what.run());
            b.addView(first, weight1());
        }
        Button remove = outlinedButton(a, a.getString(R.string.screen_app_remove), TEXT2);
        remove.setSingleLine(false);
        remove.setOnClickListener(v -> {
            McpLink.unpair(a);
            lookAgain(a);
        });
        LinearLayout.LayoutParams p = weight1();
        if (label != 0) p.setMarginStart(dp(a, 8));
        b.addView(remove, p);
        all.addView(b, below(a, 10));
    }

    private static LinearLayout.LayoutParams below(Context c, int gap) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(c, gap);
        return p;
    }

    /** The state, in the words for its row. */
    private static String says(Context c, McpLink.Look l) {
        switch (l.state) {
            case AVAILABLE:
                return c.getString(R.string.screen_app_available);
            case FOREIGN:
                return c.getString(R.string.screen_app_foreign);
            case READY:
                return c.getString(R.string.screen_app_on);
            case OFF:
                return c.getString(R.string.screen_app_off, l.label);
            case UNREACHABLE:
                return c.getString(R.string.screen_app_silent, l.label);
            case REFUSED:
                return c.getString(R.string.screen_app_refused, l.label);
            case MISSING:
                return c.getString(R.string.screen_app_missing, l.label);
            default:
                return c.getString(R.string.screen_app_outdated, l.thisIsOlder ? c.getString(R.string.app_name) : l.label);
        }
    }

    // ------------------------------------------------------------------ the page

    /** Notes the page, and hears when the user leaves it, comes back or closes it. */
    private static void on(SetupActivity a) {
        if (page.get() == a) return;
        page = new WeakReference<>(a);
        stale = true;
        connecting = false;
        note = null;
        a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityPaused(Activity x) {
                if (page.get() == a) stale = true;
            }

            @Override
            public void onActivityDestroyed(Activity x) {
                // (one that Android only makes anew still gets the dialog's answer)
                if (x.isFinishing()) McpLink.letGoOfPairing();
            }

            @Override
            public void onActivityCreated(Activity x, Bundle state) {
            }

            @Override
            public void onActivityStarted(Activity x) {
            }

            @Override
            public void onActivityResumed(Activity x) {
            }

            @Override
            public void onActivityStopped(Activity x) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity x, Bundle state) {
            }
        });
    }

    private interface Ask {
        McpLink.Look ask(Context c) throws InterruptedException;
    }

    private interface Then {
        void then(McpLink.Look l);
    }

    /** Asks on a thread of its own; then: on the main thread, unless something newer was asked meanwhile. */
    private static void ask(SetupActivity a, Ask what, Then then) {
        int mine = ++turn;
        Context app = a.getApplicationContext();
        new Thread(() -> {
            McpLink.Look l;
            try {
                l = what.ask(app);
            } catch (InterruptedException e) { // (nobody interrupts it)
                return;
            }
            a.runOnUiThread(() -> {
                boolean gone = a.isFinishing() || a.isDestroyed();
                if (mine == turn && !gone) then.then(l);
                else if (l.dialog != null) McpLink.letGoOfPairing();
            });
        }, "screen-look").start();
    }

    private static void lookAgain(SetupActivity a) {
        stale = false;
        note = null;
        ask(a, McpLink::look, l -> {
            boolean same = last != null && last.state == l.state && last.thisIsOlder == l.thisIsOlder
                    && String.valueOf(last.label).equals(l.label);
            last = l;
            if (!same) a.render();
        });
    }

    private static void open(SetupActivity a) {
        Intent i = McpLink.opens(a);
        try {
            if (i != null) {
                a.startActivity(i);
                return;
            }
        } catch (RuntimeException ignored) { // (gone since)
        }
        lookAgain(a);
    }

    // ------------------------------------------------------------------ connecting

    private static void connect(SetupActivity a) {
        if (connecting) return;
        connecting = true;
        note = null;
        ask(a, McpLink::connect, l -> {
            if (l.dialog == null) {
                settle(a, l);
            } else if (Screen.foreground != a) { // (the user has left the page: nothing opens over what they do now)
                McpLink.letGoOfPairing();
                settle(a, l);
            } else {
                last = l; // (its name, while the dialog is open)
                try {
                    // not as a new task: the dialog has to come back to this page with its answer
                    a.startActivityForResult(new Intent().setComponent(l.dialog), REQ_PAIR);
                } catch (RuntimeException e) {
                    McpLink.letGoOfPairing();
                    settle(a, l);
                    note = silent(a, l.label);
                    a.render();
                }
            }
        });
        a.render();
    }

    /** The dialog is closed. What the user said there comes from the other app itself, not from the dialog's answer. */
    static boolean result(SetupActivity a, int code) {
        if (code != REQ_PAIR) return false;
        on(a);
        connecting = true; // (the page is drawn right after this)
        ask(a, McpLink::dialogClosed, l -> settle(a, l));
        return true;
    }

    /** How the attempt ended. */
    private static void settle(SetupActivity a, McpLink.Look l) {
        connecting = false;
        stale = false;
        note = l.state == McpLink.State.UNREACHABLE ? silent(a, l.label) : l.state == McpLink.State.OUTDATED ? says(a, l) : null;
        boolean asked = l.state == McpLink.State.UNREACHABLE || l.state == McpLink.State.OUTDATED || l.state == McpLink.State.REFUSED;
        last = asked && !McpLink.paired(a) ? l.notPaired() : l;
        a.render();
    }

    private static String silent(Context c, String label) {
        return c.getString(R.string.screen_app_no_answer, label, McpLink.ownCertificate(c));
    }

    // ------------------------------------------------------------------ Check Buddy

    /** Its row, on the check's own thread. An app that isn't connected is no problem: not everybody uses one. */
    static void check(CheckActivity a, List<CheckActivity.Result> into) {
        McpLink.Look l;
        try {
            l = McpLink.look(a);
        } catch (InterruptedException e) {
            return;
        }
        if (l.state == McpLink.State.NONE || l.state == McpLink.State.FOREIGN) return;
        boolean ok = l.state == McpLink.State.READY || l.state == McpLink.State.AVAILABLE;
        String detail = l.state == McpLink.State.AVAILABLE ? a.getString(R.string.screen_app_not_connected, l.label) : says(a, l);
        switch (l.state) {
            case OFF:
            case UNREACHABLE:
                into.add(new CheckActivity.Result(a.getString(R.string.screen_app_title), false, detail, a.getString(R.string.conn_open), () -> {
                    Intent i = McpLink.opens(a);
                    try {
                        a.startActivity(i != null ? i : settings(a));
                    } catch (RuntimeException ignored) { // (gone since)
                    }
                }));
                return;
            default:
                into.add(new CheckActivity.Result(a.getString(R.string.screen_app_title), ok, detail,
                        a.getString(R.string.check_open_settings), () -> a.startActivity(settings(a))));
        }
    }

    private static Intent settings(Context c) {
        return new Intent(c, SetupActivity.class).putExtra("page", "tools");
    }
}
