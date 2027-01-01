package app.buddy.assistant;

import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import static app.buddy.assistant.Ui.*;

/**
 * Settings → Background mode: what it is, the one-time pairing with the phone's Wireless debugging (see Background),
 * and whether its helper runs. Only the user sets this up or removes it.
 */
public class BackgroundActivity extends Screen {
    /** Has this screen the window focus? Kept here for the worker threads (hasWindowFocus() is the UI thread's). */
    private volatile boolean focused;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        focused = hasFocus;
    }

    private LinearLayout body;
    private Background.Step shown;
    private boolean opened; // Developer options, once per set-up

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // from the lock's "allow it on this Wi-Fi" notification: once more, so Android's question shows now
        // Android asks about an access point only when the user switches it on in Settings (switched on by Buddy, it
        // just goes off again, measured): Settings opens on the switch
        // (once: not again when the screen is made anew, by its own recreate, a theme change or a rotation)
        if (state == null && getIntent().getBooleanExtra("debug_lock_again", false)) {
            getIntent().removeExtra("debug_lock_again");
            // Buddy flips the switch there itself (and answers Android's question), as Start now does; by hand only
            // where it can't (its accessibility service is off, or the switch wasn't found: Settings stays open on it)
            final BuddyService walker = BuddyService.get();
            if (walker == null) openWirelessDebugging();
            else new Thread(() -> {
                boolean on = Background.switchWirelessInSettings(walker);
                final BuddyService svc = BuddyService.get();
                if (on && svc != null) svc.runOnMain(() -> svc.startActivity(new Intent(svc, BackgroundActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (on) recreate();
                    else android.widget.Toast.makeText(this, R.string.debug_lock_by_hand, android.widget.Toast.LENGTH_LONG).show();
                });
            }, "debug-lock-walk").start();
        }
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.background_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(0, dp(this, 4), 0, dp(this, 32)); // (cards keep 16dp from the sides, texts 20: see in and gap)
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Background.listen(() -> runOnUiThread(this::render));
        Background.onStartEnded(() -> runOnUiThread(this::render));
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Background.onStartEnded(null);
        // the set-up goes on while the user is in Settings: it brings this screen back itself when it's done
        Background.listen(() -> {
            Background.Step s = Background.step();
            if (s == Background.Step.READY || s == Background.Step.FAILED) {
                Background.listen(null);
                BuddyService svc = BuddyService.get();
                if (svc != null) svc.runOnMain(() -> svc.startActivity(new Intent(svc, BackgroundActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
            }
        });
    }

    /**
     * Developer options, scrolled to the Wireless debugging switch where the phone's Settings knows how (Android's own
     * does since Android 11), for the user to turn it on; this screen shows how it stands when they come back.
     */
    private void openWirelessDebugging() {
        try {
            Bundle row = new Bundle();
            row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                    .putExtra(":settings:show_fragment_args", row));
            android.widget.Toast.makeText(this, R.string.debug_lock_by_hand, android.widget.Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openDeveloperOptions() {
        if (opened) return;
        opened = true;
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void render() {
        Background.Step s = Background.step();
        shown = s;
        body.removeAllViews();
        boolean working = s == Background.Step.INSTALLING || s == Background.Step.WAITING || s == Background.Step.PAIRING
                || s == Background.Step.STARTING;
        if (Background.setUp(this) && !working) {
            renderSetUp();
            return;
        }
        body.addView(text(this, getString(R.string.background_intro), 14, TEXT), gap(0));
        body.addView(text(this, getString(R.string.background_how), 13, MUTED), gap(8));
        LinearLayout steps = group(this);
        // (Developer options are said first and always: some phones tell an app they're off when they're on)
        for (int id : new int[]{R.string.background_first, R.string.background_step1, R.string.background_step2,
                R.string.background_step3}) {
            TextView st = text(this, getString(id), 14, TEXT);
            st.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
            steps.addView(st, full());
        }
        body.addView(steps, in(16));
        if (working) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(spinner(this, 20));
            TextView w = text(this, getString(s == Background.Step.INSTALLING ? R.string.background_installing
                    : s == Background.Step.WAITING ? R.string.background_waiting
                    : s == Background.Step.PAIRING ? R.string.background_pairing : R.string.background_starting), 14, TEXT);
            w.setPaddingRelative(dp(this, 12), 0, 0, 0);
            r.addView(w, weight1());
            body.addView(r, gap(18));
            if (s == Background.Step.WAITING) {
                Button again = button(this, getString(R.string.background_open_options), true);
                again.setOnClickListener(v -> {
                    opened = false;
                    openDeveloperOptions();
                });
                body.addView(again, big(14));
                Button cancel = button(this, getString(android.R.string.cancel), false);
                cancel.setOnClickListener(v -> Background.cancelSetup());
                body.addView(cancel, big(8));
            }
        } else {
            // (also from before Buddy's process started anew: the step is then forgotten, the reason is kept)
            String kept = s == Background.Step.FAILED ? Background.detail() : Background.keptWhy(this);
            if (kept != null && !kept.isEmpty()) {
                TextView why = text(this, getString(R.string.background_failed, kept), 14, ERR);
                why.setTextIsSelectable(true); // (to copy into a report)
                body.addView(why, gap(16));
            }
            Button go = button(this, getString(R.string.background_setup), true);
            go.setOnClickListener(v -> {
                BuddyService svc = BuddyService.get();
                if (svc == null) {
                    android.widget.Toast.makeText(this, R.string.background_needs_service, android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                opened = false;
                Background.beginSetup(svc);
            });
            body.addView(go, big(18));
        }
        body.addView(text(this, getString(R.string.background_usb_note), 12, MUTED), gap(18));
        body.addView(text(this, getString(R.string.background_security), 12, MUTED), gap(8));
    }

    private LinearLayout.LayoutParams big(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        p.setMargins(dp(this, 16), dp(this, top), dp(this, 16), 0);
        return p;
    }

    /** A card or a group of the page. */
    private LinearLayout.LayoutParams in(int top) {
        LinearLayout.LayoutParams p = inset(this);
        p.topMargin = dp(this, top);
        return p;
    }

    /** A text of the page. */
    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.setMargins(dp(this, 20), dp(this, top), dp(this, 20), 0);
        return p;
    }

    /** How it stands, at the top: a sign in a circle, the state and what it means. */
    private void sign(FrameLayout circle, int icon, int color) {
        circle.removeAllViews();
        circle.setBackground(oval(Theme.withAlpha(color, 0x26)));
        circle.addView(icon(this, icon, color, 24), new FrameLayout.LayoutParams(dp(this, 24), dp(this, 24), Gravity.CENTER));
    }

    private LinearLayout section(int heading) {
        body.addView(sectionLabel(this, getString(heading)), full());
        LinearLayout g = rowGroup(this, CARD, 16);
        body.addView(g, inset(this));
        return g;
    }

    /**
     * Paired: whether the helper runs and what is in its way, then the switches (what chats do, what keeps it running,
     * phone commands), how it works, and Remove.
     */
    private void renderSetUp() {
        LinearLayout hero = group(this);
        LinearLayout head = row(this);
        head.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
        final FrameLayout circle = new FrameLayout(this);
        sign(circle, R.drawable.ms_check, OK);
        head.addView(circle, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        LinearLayout words = column(this);
        words.setPaddingRelative(dp(this, 14), 0, 0, 0);
        final TextView status = title(this, getString(R.string.background_ready), 17);
        words.addView(status);
        final TextView info = text(this, getString(R.string.background_ready_short), 14, TEXT2);
        info.setLineSpacing(dp(this, 2), 1f);
        info.setPaddingRelative(0, dp(this, 2), 0, 0);
        info.setTextIsSelectable(true); // (what adb said, to copy into a report)
        words.addView(info);
        head.addView(words, weight1());
        hero.addView(head, full());
        body.addView(hero, in(0));
        final LinearLayout off = offCard(); // (shows a moment later, if it's so)
        body.addView(off, in(12));
        final Button start = button(this, getString(R.string.background_start_now), true);
        start.setVisibility(View.GONE);
        body.addView(start, big(14));
        final Button pair = button(this, getString(R.string.chat_bg_pair_again), false);
        pair.setVisibility(View.GONE);
        body.addView(pair, big(8));
        pair.setOnClickListener(v -> {
            BuddyService svc = BuddyService.get();
            if (svc == null) {
                android.widget.Toast.makeText(this, R.string.background_needs_service, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            opened = false;
            Background.beginSetup(svc);
        });
        Runnable check = () -> new Thread(() -> {
            boolean alive = Background.alive(this);
            boolean older = !alive && Background.olderRunning(this);
            String problem = alive ? Background.problem(this) : null;
            // (not started again after a restart although that's switched on: why, where it would say it isn't running)
            String restart = alive || older || !Prefs.backgroundRestart(this) ? null : Background.restartNote();
            // why the last Start now or Pair again didn't work: also from before this screen was drawn, with an older
            // helper still running, and after a Pair again (which showed nothing here: issues #93, #105)
            String last = alive ? null : Background.keptWhy(this);
            boolean again = last != null && Prefs.backgroundWhyPair(this);
            runOnUiThread(() -> {
                status.setText(alive ? R.string.background_ready : R.string.background_paired);
                boolean bad = problem != null || last != null || restart != null;
                sign(circle, alive && !bad ? R.drawable.ms_check : R.drawable.ms_warning, bad ? ERR : alive ? OK : WARN);
                if (!alive && Background.startBusy()) { // (a Start now from before this screen was drawn: still at it)
                    info.setText(R.string.background_starting);
                    start.setVisibility(View.VISIBLE);
                    start.setEnabled(false);
                    return;
                }
                if (problem != null) info.setText(getString(R.string.background_failed, problem));
                else if (last != null) {
                    info.setText((older ? getString(R.string.background_older) + "\n\n" : "")
                            + getString(R.string.background_failed, last));
                    if (again) pair.setVisibility(View.VISIBLE); // Wireless debugging forgot Buddy, or pairing failed
                } else if (restart != null) info.setText(getString(R.string.background_failed, restart));
                else info.setText(alive ? R.string.background_ready_short
                        : older ? R.string.background_older : R.string.background_asleep);
                start.setVisibility(alive ? View.GONE : View.VISIBLE);
                start.setEnabled(true);
            });
        }).start();
        start.setOnClickListener(v -> {
            start.setEnabled(false);
            info.setText(R.string.background_starting);
            new Thread(() -> {
                String why = Background.start(this, true);
                BuddyService svc = BuddyService.get(); // Buddy may have walked Settings for it: back here
                if (svc != null && !focused) svc.runOnMain(() -> svc.startActivity(new Intent(svc, BackgroundActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return; // (rotated or closed meanwhile: the new screen checks anew)
                    if (why != null) {
                        info.setText(getString(R.string.background_failed, why));
                        sign(circle, R.drawable.ms_warning, ERR);
                        start.setEnabled(true);
                        if (why.contains("paired")) pair.setVisibility(View.VISIBLE); // Wireless debugging forgot Buddy
                    } else {
                        status.setText(R.string.background_ready);
                        info.setText(R.string.background_ready_short);
                        sign(circle, R.drawable.ms_check, OK);
                        start.setVisibility(View.GONE);
                        check.run(); // it runs, but may say this phone gives it no screens
                    }
                });
            }).start();
        });
        check.run();
        if (!DebugLock.on(this)) offShown(off, start);

        LinearLayout chats = section(R.string.ui_nav_chats);
        chats.addView(switchRow(this, getString(R.string.background_default), getString(R.string.background_default_info),
                Prefs.backgroundDefault(this), on -> Prefs.setBackgroundDefault(this, on)));
        // a video that plays by itself on a hidden screen would be heard through the speaker
        chats.addView(infoSwitchRow(this, getString(R.string.background_mute), getString(R.string.background_mute_short),
                getString(R.string.background_mute_info), Prefs.muteHidden(this), on -> {
                    Prefs.setMuteHidden(this, on);
                    HiddenMute.check(this);
                }));

        LinearLayout keep = section(R.string.background_keep);
        keep.addView(switchRow(this, getString(R.string.stay_up), getString(R.string.stay_up_info), Prefs.staysUp(this),
                on -> BuddyCore.get().stayUp(on)));
        // after a restart of the phone Buddy starts the helper again itself, where the phone lets it switch Wireless
        // debugging on (it says so where it doesn't: the switch can't do anything there)
        Toggle restart = on -> Background.setRestart(this, on);
        String after = getString(R.string.background_restart);
        keep.addView(Background.canSwitchWireless(this) ? infoSwitchRow(this, after, getString(R.string.background_restart_short),
                getString(R.string.background_restart_info), Prefs.backgroundRestart(this), restart)
                : switchRow(this, after, getString(R.string.background_restart_cant), Prefs.backgroundRestart(this), restart));
        // the phone switches Wireless debugging off now and then; without it the helper can't be started again
        final SwitchRow lock = infoSwitchRow(this, getString(R.string.debug_lock), getString(R.string.debug_lock_short),
                getString(R.string.debug_lock_info), Prefs.debugLock(this), on -> {
                    Prefs.setDebugLock(this, on);
                    DebugLock.changed();
                });
        keep.addView(lock);
        // Wireless debugging needs Wi-Fi: with this, the helper can start again without it (see FixedPort)
        final TextView fixed = text(this, "", 13, MUTED);
        final Runnable fixedState = () -> new Thread(() -> {
            boolean on = Prefs.backgroundFixed(this), open = on && Background.fixedOpen();
            boolean free = open && DebugLock.notNeeded(this); // (Buddy then leaves Wireless debugging off)
            runOnUiThread(() -> {
                lock.line(free ? R.string.debug_lock_not_needed : R.string.debug_lock_short);
                fixed.setText(open ? R.string.background_fixed_on : R.string.background_fixed_later);
                fixed.setVisibility(on ? View.VISIBLE : View.GONE);
            });
        }, "fixed-port-shown").start();
        LinearLayout port = column(this); // (one row: how it stands goes with its switch)
        port.addView(infoSwitchRow(this, getString(R.string.background_fixed), getString(R.string.background_fixed_short),
                getString(R.string.background_fixed_info), Prefs.backgroundFixed(this), on -> {
                    fixed.setVisibility(View.GONE); // (until it's done)
                    Background.setFixedPort(getApplicationContext(), on, () -> {
                        fixedState.run();
                        check.run();
                    });
                }), full());
        fixed.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 14));
        fixed.setVisibility(View.GONE);
        port.addView(fixed, full());
        fixedState.run();
        keep.addView(port);

        // phone commands (issue #22): the agent's own command line on the phone, through the same helper
        LinearLayout commands = section(R.string.background_shell);
        final LinearLayout ask = infoSwitchRow(this, getString(R.string.background_shell_ask), getString(R.string.background_shell_ask_short),
                getString(R.string.background_shell_ask_info), Prefs.phoneShellAsk(this), on -> Prefs.setPhoneShellAsk(this, on));
        ask.setVisibility(Prefs.phoneShell(this) ? View.VISIBLE : View.GONE);
        commands.addView(infoSwitchRow(this, getString(R.string.background_shell_switch), getString(R.string.background_shell_short),
                getString(R.string.background_shell_info), Prefs.phoneShell(this), on -> {
                    Prefs.setPhoneShell(this, on);
                    ask.setVisibility(on ? View.VISIBLE : View.GONE);
                }));
        commands.addView(ask);
        commands.addView(infoSwitchRow(this, getString(R.string.background_install), getString(R.string.background_install_short),
                getString(R.string.background_install_info), Prefs.quietInstall(this), on -> Prefs.setQuietInstall(this, on)));

        LinearLayout how = rowGroup(this, CARD, 16);
        String about = getString(R.string.background_about);
        how.addView(linkRow(this, about, null, null, v -> infoSheet(this, about, getString(R.string.background_intro) + "\n\n"
                + getString(R.string.background_ready_info) + "\n\n" + getString(R.string.background_how) + "\n\n"
                + getString(R.string.background_usb_note) + "\n\n" + getString(R.string.background_security))));
        body.addView(how, in(20));
        Button remove = dangerButton(this, getString(R.string.background_remove));
        remove.setOnClickListener(v -> confirmSheet(this, getString(R.string.background_remove_title),
                getString(R.string.background_remove_text), getString(R.string.setup_remove), true, true, () -> {
                    Background.remove(this);
                    render();
                }));
        body.addView(remove, big(12));
    }

    /**
     * The card that says Wireless debugging is off right now, with the way to turn it on: said here too, not only in a
     * notification. Hidden until offShown finds that it is.
     */
    private LinearLayout offCard() {
        final LinearLayout warn = column(this);
        warn.setVisibility(View.GONE);
        warn.setBackground(outlined(this, CARD, 20, ERR, 1));
        warn.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        warn.addView(title(this, getString(R.string.debug_lock_off_title), 15));
        TextView wt = text(this, getString(R.string.debug_lock_settings_text), 14, TEXT2);
        wt.setPaddingRelative(0, dp(this, 4), 0, dp(this, 10));
        warn.addView(wt);
        Button on = button(this, getString(R.string.debug_lock_turn_on), true);
        on.setOnClickListener(v -> {
            v.setEnabled(false);
            new Thread(() -> {
                // Buddy switches it on itself where the phone gave it the right, or through the helper while that
                // runs. Else (the helper went with it) it does what Start now does: it opens Developer options,
                // flips the switch there and starts the helper. Before, the button only opened Settings on the
                // switch and left the tap to the user, which read as "nothing happened"
                boolean can = Background.canSwitchWireless(this) || Background.alive(this);
                BuddyService walker = can ? null : BuddyService.get();
                if (walker != null) {
                    Background.start(this, true); // (why it didn't work, if it didn't, is kept and shown below)
                    BuddyService svc = BuddyService.get(); // Buddy walked Settings for it: back here
                    if (svc != null && !focused) svc.runOnMain(() -> svc.startActivity(new Intent(svc, BackgroundActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) recreate();
                    });
                    return;
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    v.setEnabled(true);
                    if (can) {
                        DebugLock.changed(); // one more try: Android's question comes up if it has one
                        v.postDelayed(() -> { // (it tries after a moment, and the phone answers after another)
                            if (!isFinishing() && !isDestroyed()) recreate();
                        }, 6000);
                        return;
                    }
                    openWirelessDebugging();
                });
            }, "debug-lock-on").start();
        });
        warn.addView(on, wrap());
        return protect(warn);
    }

    /** Shows that card once the helper, if it runs, agrees that it's off, and Start now steps back beside its button. */
    private void offShown(LinearLayout card, Button start) {
        // (some phones answer "off" to an app whatever the switch says; issue #105: this card on a phone that was connected)
        new Thread(() -> {
            boolean off = !DebugLock.reallyOn(this) && !DebugLock.notNeeded(this);
            runOnUiThread(() -> {
                if (!off || isFinishing()) return;
                card.setVisibility(View.VISIBLE);
                start.setTextColor(TEXT);
                start.setBackground(rounded(this, CARD2, 14));
            });
        }, "debug-lock-shown").start();
    }
}
