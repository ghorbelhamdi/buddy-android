package app.buddy.assistant;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.text.LineBreaker;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * Buddy MCP's launcher screen. Until the user has agreed to it, it says what the accessibility service does and with
 * what it reads, before Android's settings open (setup). After that: whether screen access is on, what keeps it from
 * working well, the app the user connected, which can be removed here, and what agents may do.
 */
public class McpMainActivity extends McpScreen {
    /** The full Buddy, whose accessibility service is another one. */
    private static final String FULL_BUDDY = "app.buddy.assistant";

    private static final int REQ_IMPORT = 2;

    private FrameLayout page;
    /** The notice that screen access is off was tapped: what the service does comes before the way to turn it on. */
    private boolean turnOnFirst;

    /** A card was answered on this screen: the app it is about comes back to the front (main thread). */
    static boolean leave() {
        return shown instanceof McpMainActivity && shown.moveTaskToBack(true);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = new FrameLayout(this);
        page.setBackgroundColor(BG);
        page.setFitsSystemWindows(true);
        setContentView(protect(page)); // only the user decides here, never an agent
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        long card = getIntent().getLongExtra(McpCards.EXTRA_CARD, 0);
        getIntent().removeExtra(McpCards.EXTRA_CARD);
        if (card != 0 && McpScreenHost.cards().overOtherApps(card)) { // it stands over the app it is about, which this would hide
            moveTaskToBack(true);
            return;
        }
        turnOnFirst |= getIntent().getBooleanExtra(McpNotice.EXTRA_TURN_ON, false);
        getIntent().removeExtra(McpNotice.EXTRA_TURN_ON);
        shown = this;
        render();
        // (Android's setting says it is on, and it isn't there yet: does it come?)
        if (ScreenService.get() == null && Edition.accessibilityEnabled(this)) page.postDelayed(this::again, McpScreenHost.STARTS_MS);
        // Asked by itself once, when there is something to show in them; from then on the row on the page asks
        if (Edition.accessibilityEnabled(this) && !noticesAllowed() && !asked()) askForNotices();
        backFromSettings();
    }

    private void again() {
        if (shown == this) render();
    }

    @Override
    void render() {
        boolean on = Edition.accessibilityEnabled(this);
        if (on) turnOnFirst = false;
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(on || Prefs.a11yConsent(this) && !turnOnFirst ? home(on) : setup());
        ScrollView old = (ScrollView) page.getChildAt(0);
        int y = old == null ? 0 : old.getScrollY();
        page.removeAllViews();
        page.addView(sv);
        McpCards cards = McpScreenHost.cards();
        McpCards.Waiting card = cards.inApp();
        if (card != null) { // (Android didn't let it show over the app it is about)
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            p.setMargins(dp(this, 12), 0, dp(this, 12), dp(this, 20));
            page.addView(OverlayCard.view(this, card, cards), p);
        }
        if (y > 0) sv.post(() -> sv.scrollTo(0, y));
    }

    // ------------------------------------------------------------------ before screen access was agreed to

    private View setup() {
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 24), dp(this, 56), dp(this, 24), dp(this, 28));
        c.addView(appIcon(72));
        TextView t = line(R.string.mcp_setup_title, 28, 35, 600, TEXT);
        t.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED);
        t.setAccessibilityHeading(true);
        c.addView(t, below(24));
        c.addView(point(R.drawable.mcp_eye, R.string.mcp_setup_read, R.string.mcp_setup_read_info), below(32));
        c.addView(point(R.drawable.mcp_tap, R.string.mcp_setup_tap, R.string.mcp_setup_tap_info), below(22));
        c.addView(point(R.drawable.mcp_shield, R.string.mcp_setup_ask, R.string.mcp_setup_ask_info), below(22));
        Collection<PairBook.Pair> pairs = McpScreenHost.pairs().all();
        if (!pairs.isEmpty()) { // (it was allowed before screen access ever was: Allow doesn't wait for that)
            c.addView(label(R.string.mcp_connected_app), below(8));
            c.addView(connected(pairs), full());
        }
        View space = new View(this); // the buttons at the bottom of a tall screen, and close below the text on a short one
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(1, 0, 1);
        c.addView(space, sp);
        c.addView(line(R.string.mcp_setup_android, 14, 20, 400, MUTED), below(24));
        c.addView(turnOn(), below(16));
        c.addView(greyedOut(), below(8));
        return c;
    }

    // ------------------------------------------------------------------ the page

    private View home(boolean on) {
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 24), dp(this, 16), dp(this, 16));
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 8), 0, dp(this, 8), 0);
        top.addView(appIcon(40));
        TextView name = line(R.string.mcp_app_name, 24, 32, 600, TEXT);
        name.setPaddingRelative(dp(this, 12), 0, 0, 0);
        name.setAccessibilityHeading(true);
        top.addView(name, weight1());
        c.addView(top, full());
        Collection<PairBook.Pair> pairs = McpScreenHost.pairs().all();
        if (pairs.isEmpty()) McpNotice.accessOn(this); // (nobody needs it, on or off)
        c.addView(status(on, pairs), below(16));
        if (!on) {
            c.addView(turnOn(), below(16));
            c.addView(greyedOut(), below(8));
        }
        if (on && McpTryIt.offered(this)) c.addView(McpTryIt.view(this), below(16));

        LinearLayout look = card();
        if (!noticesOn()) {
            addToGroup(this, look, link(R.drawable.mcp_bell, ERR, getString(R.string.mcp_notices_title),
                    getString(R.string.mcp_notices_info), v -> fixNotices()), 56);
        }
        if (McpAccessService.listed(this, FULL_BUDDY)) {
            addToGroup(this, look, link(R.drawable.mcp_alert, ERR, getString(R.string.mcp_both_title),
                    getString(R.string.mcp_both_info), v -> open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))), 56);
        }
        if (look.getChildCount() > 0) c.addView(look, below(16));

        c.addView(label(R.string.mcp_connected_app), full());
        c.addView(pairs.isEmpty() ? noneConnected() : connected(pairs), full());

        c.addView(label(R.string.mcp_may), full());
        c.addView(mayDo(), full());

        LinearLayout more = card();
        List<RiskLog.Entry> done = McpScreenHost.log().all();
        addToGroup(this, more, link(R.drawable.mcp_clock, ACCENT_TEXT, getString(R.string.mcp_log_title),
                done.isEmpty() ? getString(R.string.mcp_log_none) : what(done.get(0)) + " · " + when(done.get(0).at), v -> approved()), 56);
        addToGroup(this, more, link(R.drawable.mcp_file, ACCENT_TEXT, getString(R.string.mcp_move), getString(R.string.mcp_move_info),
                v -> move()), 56);
        String wrong = wrong(on, pairs);
        addToGroup(this, more, link(R.drawable.mcp_check, ACCENT_TEXT, getString(R.string.mcp_check),
                wrong == null ? getString(R.string.mcp_check_good) : getString(R.string.mcp_check_look, wrong), v -> check()), 56);
        addToGroup(this, more, link(R.drawable.mcp_info, ACCENT_TEXT, getString(R.string.mcp_about),
                getString(R.string.mcp_about_info, BuildInfo.VERSION), v -> about()), 56);
        c.addView(more, below(16));
        return c;
    }

    // ------------------------------------------------------------------ what agents may do

    private View mayDo() {
        LinearLayout g = card();
        addToGroup(this, g, link(R.drawable.mcp_shield, ACCENT_TEXT, getString(R.string.perms_title), modes(),
                v -> startActivity(new Intent(this, AppPermissionsActivity.class))), 56);
        int off = 0;
        for (String tool : McpToolsActivity.tools(this).keySet()) if (!ToolSwitch.on(this, tool)) off++;
        addToGroup(this, g, link(R.drawable.mcp_tools, ACCENT_TEXT, getString(R.string.tools_title),
                off == 0 ? getString(R.string.mcp_tools_all) : getString(R.string.mcp_tools_off, off),
                v -> startActivity(new Intent(this, McpToolsActivity.class))), 56);
        int routines = Routines.all(this).size();
        addToGroup(this, g, link(R.drawable.mcp_routine, ACCENT_TEXT, getString(R.string.routines_title),
                routines == 0 ? getString(R.string.routines_none) : getString(R.string.mcp_routines_saved, routines),
                v -> startActivity(new Intent(this, RoutinesActivity.class))), 56);
        addToGroup(this, g, beside(getString(R.string.mcp_ask_new), getString(R.string.mcp_ask_new_info, getString(R.string.perms_mode_hard)),
                Prefs.askNewApps(this), on -> Prefs.setAskNewApps(this, on)), 56);
        addToGroup(this, g, beside(getString(R.string.setup_agents_tap), getString(R.string.mcp_tap_buddy_info),
                Prefs.agentsTapBuddy(this), on -> Prefs.setAgentsTapBuddy(this, on)), 56);
        addToGroup(this, g, link(R.drawable.mcp_alert, ERR, getString(R.string.mcp_stop), getString(R.string.mcp_stop_info), v -> {
            RunControl.stop(); // (also without the service: a call may wait in Buddy Code)
            Toast.makeText(this, R.string.service_stopped_toast, Toast.LENGTH_LONG).show();
        }), 56);
        return g;
    }

    /** A switch among rows with an icon: its text begins where theirs does. */
    private View beside(String title, String info, boolean on, Toggle flipped) {
        View r = toggle(title, info, on, flipped);
        r.setPaddingRelative(dp(this, 56), r.getPaddingTop(), r.getPaddingEnd(), r.getPaddingBottom());
        return r;
    }

    /** "Trust: 2 · Smart: 1 · The others: Ask first", of the apps that are installed. */
    private String modes() {
        int trust = 0, smart = 0;
        for (Map.Entry<String, String> e : Prefs.appSafetyAll(this).entrySet()) {
            if (McpScreenHost.pairs().info(e.getKey()) == null) continue;
            if ("trust".equals(e.getValue())) trust++;
            else if ("smart".equals(e.getValue())) smart++;
        }
        String hard = getString(R.string.perms_mode_hard);
        if (trust + smart == 0) return getString(R.string.perms_all_apps) + ": " + hard;
        return (trust == 0 ? "" : getString(R.string.perms_mode_trust) + ": " + trust + " · ")
                + (smart == 0 ? "" : getString(R.string.perms_mode_smart) + ": " + smart + " · ") + getString(R.string.mcp_others, hard);
    }

    // ------------------------------------------------------------------ is everything ready

    /** The first thing that is in the agents' way, or null. */
    private String wrong(boolean on, Collection<PairBook.Pair> pairs) {
        if (!on) return getString(R.string.mcp_access_off);
        if (!noticesOn()) return getString(R.string.mcp_notices_title);
        return pairs.isEmpty() ? getString(R.string.mcp_connected_app) : null;
    }

    /** Android doesn't end this app in the background to save battery. */
    private boolean leftRunning() {
        return getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
    }

    /** What agents need, and how each part is now; a row leads to where the user changes it. */
    private void check() {
        LinearLayout c = column(this);
        c.addView(heading(R.string.mcp_check), full());
        LinearLayout g = card();
        g.setBackground(rounded(this, CARD2, 22));
        c.addView(g, below(16));
        Dialog d = bottomSheet(this, protect(c));
        boolean on = Edition.accessibilityEnabled(this);
        Intent access = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        if (on) part(g, d, true, getString(R.string.mcp_access_on), getString(R.string.mcp_service_label), () -> open(access));
        else if (McpAccessService.listed(this, getPackageName()))
            part(g, d, false, getString(R.string.mcp_access_off), getString(R.string.mcp_check_stuck), () -> open(access));
        else part(g, d, false, getString(R.string.mcp_access_off), getString(R.string.mcp_access_off_info), () -> {
            turnOnFirst = true;
            render();
        });
        if (noticesOn()) part(g, d, true, getString(R.string.mcp_notices_on), getString(R.string.walk_notify), this::fixNotices);
        else part(g, d, false, getString(R.string.mcp_notices_title), getString(R.string.mcp_notices_info), this::fixNotices);
        Collection<PairBook.Pair> pairs = McpScreenHost.pairs().all();
        if (pairs.isEmpty()) part(g, d, false, getString(R.string.mcp_connected_app), howToConnect(), null);
        for (PairBook.Pair p : pairs) {
            PackageInfo app = McpScreenHost.pairs().info(p.pkg);
            if (app != null) part(g, d, true, McpScreenHost.pairs().label(app), used(p), () -> manage(p));
        }
        boolean left = leftRunning();
        // (on for nearly every app, and mostly no harm, so it is no fault here)
        part(g, d, left ? R.drawable.mcp_check : R.drawable.mcp_info, left ? OK : MUTED, getString(R.string.check_battery),
                getString(left ? R.string.rules_tag_off : R.string.mcp_battery_on),
                () -> open(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        d.show();
    }

    private void part(LinearLayout g, Dialog d, boolean good, String title, String info, Runnable go) {
        part(g, d, good ? R.drawable.mcp_check : R.drawable.mcp_alert, good ? OK : ERR, title, info, go);
    }

    private void part(LinearLayout g, Dialog d, int icon, int color, String title, String info, Runnable go) {
        addToGroup(this, g, link(icon, color, title, info, v -> {
            d.dismiss();
            if (go != null) go.run();
        }), 56);
    }

    // ------------------------------------------------------------------ export and import

    private void move() {
        LinearLayout c = column(this);
        c.addView(heading(R.string.mcp_move), full());
        c.addView(line(R.string.mcp_move_text, 15, 22, 400, TEXT2), below(8));
        TextView in = OverlayCard.button(this, R.string.skills_import, CARD2, TEXT), out = OverlayCard.button(this, R.string.mcp_move_export, ACCENT, ON_ACCENT);
        c.addView(side(in, out), below(24));
        Dialog d = bottomSheet(this, protect(c));
        byHand(in);
        in.setOnClickListener(v -> {
            d.dismiss();
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT);
            } catch (ActivityNotFoundException e) { // (a phone without Android's file picker)
                failed(e);
            }
        });
        out.setOnClickListener(v -> {
            d.dismiss();
            work(() -> {
                String name = McpBackup.export(getApplicationContext());
                return () -> Toast.makeText(this, getString(R.string.backup_made, name), Toast.LENGTH_LONG).show();
            });
        });
        d.show();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_IMPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri file = data.getData();
        work(() -> {
            McpBackup.Plan plan;
            try (InputStream in = getContentResolver().openInputStream(file)) {
                McpBackup.Settings read = in == null ? null : McpBackup.read(in);
                if (read == null) throw new IOException(getString(R.string.mcp_import_bad));
                plan = McpBackup.plan(this, read);
            }
            return () -> ask(plan);
        });
    }

    private interface Work {
        /** Off the main thread; what it returns happens on it, while this screen is still there. */
        Runnable run() throws Exception;
    }

    private void work(Work w) {
        new Thread(() -> {
            Runnable then;
            try {
                then = w.run();
            } catch (Exception e) {
                then = () -> failed(e);
            }
            Runnable after = then;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) after.run();
            });
        }, "settings-file").start();
    }

    private void failed(Exception e) {
        Toast.makeText(this, getString(R.string.backup_failed, e.getMessage() == null ? e.toString() : e.getMessage()), Toast.LENGTH_LONG).show();
    }

    /**
     * What the file holds, before anything of it is taken. What would let agents do more than here is listed, and only
     * the user's fingerprint or PIN takes that too; on a phone without a screen lock a tick of its own does.
     */
    private void ask(McpBackup.Plan plan) {
        if (plan.empty()) {
            Toast.makeText(this, R.string.mcp_import_none, Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout c = column(this);
        c.addView(heading(R.string.mcp_import_title), full());
        c.addView(line(getString(R.string.perms_title) + ": " + plan.modes.size() + " · " + getString(R.string.perms_button_rules) + ": "
                + plan.rules() + " · " + getString(R.string.routines_title) + ": " + plan.routines.size(), TEXT), below(8));
        c.addView(line(R.string.mcp_import_over, 14, 20, 400, MUTED), below(4));
        if (!plan.replaced.isEmpty())
            c.addView(line(getString(R.string.mcp_import_replaces, TextUtils.join(", ", plan.replaced)), TEXT2), below(12));
        CheckBox tick = null;
        if (!plan.looser.isEmpty()) {
            LinearLayout box = column(this);
            box.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
            box.setBackground(rounded(this, ERR_SOFT, 16));
            box.addView(line(R.string.mcp_import_looser, 14, 20, 600, TEXT), full());
            for (String what : plan.looser) box.addView(line(what, TEXT), below(4));
            c.addView(box, below(16));
            if (!hasLock()) {
                tick = new CheckBox(this);
                tick.setText(R.string.mcp_import_tick);
                tick.setTextColor(TEXT);
                tick.setTextSize(14);
                tick.setButtonTintList(ColorStateList.valueOf(ACCENT_TEXT));
                byHand(tick);
                c.addView(tick, below(8));
            }
        }
        TextView all = OverlayCard.button(this, plan.looser.isEmpty() ? R.string.skills_import : R.string.mcp_import_all, ACCENT, ON_ACCENT),
                strict = OverlayCard.button(this, R.string.mcp_import_strict, CARD2, TEXT),
                close = OverlayCard.button(this, R.string.common_close, CARD2, TEXT);
        if (plan.looser.isEmpty()) c.addView(side(close, all), below(24));
        else {
            c.addView(all, below(24));
            c.addView(side(close, strict), below(10));
        }
        Dialog d = bottomSheet(this, protect(c));
        byHand(all);
        byHand(strict);
        close.setOnClickListener(v -> d.dismiss());
        strict.setOnClickListener(v -> take(plan, false, d));
        if (tick != null) {
            enable(all, false);
            tick.setOnCheckedChangeListener((b, on) -> enable(all, on));
        }
        all.setOnClickListener(v -> {
            if (plan.looser.isEmpty()) take(plan, false, d);
            else if (hasLock()) unlock(getString(R.string.mcp_import_title), () -> take(plan, true, d));
            else if (all.isEnabled()) take(plan, true, d);
        });
        d.show();
    }

    private static void enable(View b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1 : 0.4f);
    }

    private void take(McpBackup.Plan plan, boolean looser, Dialog d) {
        d.dismiss();
        work(() -> {
            List<String> left = plan.take(getApplicationContext(), looser);
            return () -> {
                render();
                Toast.makeText(this, left.isEmpty() ? getString(R.string.mcp_import_done)
                        : getString(R.string.mcp_import_left, TextUtils.join(", ", left)), Toast.LENGTH_LONG).show();
            };
        });
    }

    // ------------------------------------------------------------------ the connected app

    /** (In Buddy Code's own words for the two places, so they are found there in every language.) */
    private String howToConnect() {
        return getString(R.string.mcp_connected_none, getString(R.string.setup_settings_title), getString(R.string.settings_tools));
    }

    private View noneConnected() {
        TextView none = line(0, 15, 22, 400, TEXT2);
        none.setText(howToConnect());
        none.setPaddingRelative(dp(this, 20), dp(this, 16), dp(this, 20), dp(this, 16));
        none.setBackground(rounded(this, CARD, 22));
        return none;
    }

    /** The apps the user lets use the screen, a row each. */
    private View connected(Collection<PairBook.Pair> pairs) {
        LinearLayout g = card();
        for (PairBook.Pair p : pairs) {
            Pairs all = McpScreenHost.pairs();
            PackageInfo app = all.info(p.pkg);
            if (app == null) continue; // (uninstalled just now)
            addToGroup(this, g, link(OverlayCard.appIcon(this, p.pkg, 36), all.label(app), used(p), v -> manage(p)), 68);
        }
        return g;
    }

    /** Where it was installed from, and when it connected last. */
    private String used(PairBook.Pair p) {
        String from = getString(McpScreenHost.pairs().fromPlay(p.pkg) ? R.string.mcp_from_play : R.string.mcp_from_other);
        return p.used == 0 ? getString(R.string.mcp_used_never, from) : getString(R.string.mcp_used, from, when(p.used));
    }

    /** The time alone for today, else with its day. */
    private String when(long at) {
        return DateUtils.formatDateTime(this, at, DateUtils.isToday(at) ? DateUtils.FORMAT_SHOW_TIME
                : DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
    }

    /** Which app exactly this is, and the way to end it. */
    private void manage(PairBook.Pair p) {
        Pairs all = McpScreenHost.pairs();
        PackageInfo app = all.info(p.pkg);
        if (app == null) { // (its row goes)
            render();
            return;
        }
        LinearLayout c = column(this);
        LinearLayout top = row(this);
        top.addView(OverlayCard.appIcon(this, p.pkg, 48));
        LinearLayout tx = column(this);
        tx.setPaddingRelative(dp(this, 16), 0, 0, 0);
        TextView name = line(0, 20, 28, 600, TEXT);
        name.setText(all.label(app));
        name.setAccessibilityHeading(true);
        tx.addView(name, full());
        tx.addView(small(getString(R.string.mcp_connected_on, DateUtils.formatDateTime(this, p.allowed, DateUtils.FORMAT_SHOW_DATE))), full());
        top.addView(tx, weight1());
        c.addView(top, full());
        c.addView(small(getString(all.fromPlay(p.pkg) ? R.string.mcp_pair_from_play : R.string.mcp_pair_from_other)), below(16));
        c.addView(small(p.pkg), full());
        c.addView(small(getString(R.string.mcp_certificate, CallerRules.brief(p.digest))), full());
        c.addView(line(R.string.mcp_remove_info, 15, 22, 400, TEXT2), below(16));
        LinearLayout buttons = row(this);
        TextView remove = OverlayCard.button(this, R.string.setup_remove, ERR_SOFT, ERR), close = OverlayCard.button(this, R.string.common_close, CARD2, TEXT);
        buttons.addView(remove, weight1());
        LinearLayout.LayoutParams second = weight1();
        second.setMarginStart(dp(this, 10));
        buttons.addView(close, second);
        c.addView(buttons, below(24));
        Dialog d = bottomSheet(this, protect(c));
        byHand(remove);
        remove.setOnClickListener(v -> {
            all.remove(p.pkg);
            d.dismiss();
        });
        close.setOnClickListener(v -> d.dismiss());
        d.show();
    }

    // ------------------------------------------------------------------ what was done after a yes

    /** The last risky steps, the newest first, and Clear. */
    private void approved() {
        List<RiskLog.Entry> done = McpScreenHost.log().all();
        LinearLayout c = column(this);
        TextView t = line(R.string.mcp_log_title, 20, 28, 600, TEXT);
        t.setAccessibilityHeading(true);
        c.addView(t, full());
        c.addView(small(getString(R.string.mcp_log_info)), below(8));
        if (done.isEmpty()) c.addView(line(R.string.mcp_log_none, 15, 22, 400, TEXT2), below(16));
        for (RiskLog.Entry e : done) {
            LinearLayout r = row(this);
            r.addView(texts(what(e), getString(how(e.by)), 19), weight1());
            TextView at = small(when(e.at));
            at.setPaddingRelative(dp(this, 12), 0, 0, 0);
            r.addView(at);
            c.addView(r, below(16));
        }
        LinearLayout buttons = row(this);
        TextView close = OverlayCard.button(this, R.string.common_close, CARD2, TEXT);
        Dialog d = bottomSheet(this, protect(c));
        if (!done.isEmpty()) {
            TextView clear = OverlayCard.button(this, R.string.rules_activity_clear, ERR_SOFT, ERR);
            byHand(clear);
            clear.setOnClickListener(v -> {
                McpScreenHost.log().clear();
                d.dismiss();
                render();
            });
            buttons.addView(clear, weight1());
        }
        LinearLayout.LayoutParams last = weight1();
        last.setMarginStart(done.isEmpty() ? 0 : dp(this, 10));
        buttons.addView(close, last);
        c.addView(buttons, below(24));
        close.setOnClickListener(v -> d.dismiss());
        d.show();
    }

    /** "Send in Messages" */
    private String what(RiskLog.Entry e) {
        String what = RiskLog.ENTER.equals(e.kind) ? getString(R.string.mcp_log_enter)
                : RiskLog.OPEN_URL.equals(e.kind) ? getString(R.string.mcp_log_link, e.what)
                : e.what.isEmpty() ? getString(R.string.mcp_log_unnamed) : e.what;
        return e.app.isEmpty() ? what : getString(R.string.mcp_log_in, what, e.app);
    }

    private static int how(String by) {
        switch (by) {
            case Risk.BY_USER: return R.string.mcp_by_user;
            case Risk.BY_CONFIRM: return R.string.mcp_by_confirm;
            case Risk.BY_RULE: return R.string.mcp_by_rule;
            case Risk.BY_COUNTDOWN: return R.string.mcp_by_countdown;
            case Risk.BY_REVIEWER: return R.string.mcp_by_reviewer;
            default: return R.string.mcp_by_other;
        }
    }

    private View status(boolean on, Collection<PairBook.Pair> pairs) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 20), dp(this, 16), dp(this, 20), dp(this, 16));
        int bg = on ? (DARK ? 0xFF17261E : Theme.blend(OK, CARD, 0.14f)) : CARD;
        r.setBackground(rounded(this, bg, 22));
        r.addView(icon(this, on ? R.drawable.mcp_check : R.drawable.mcp_alert, on ? OK : ERR, 26));
        LinearLayout tx = column(this);
        tx.setPaddingRelative(dp(this, 16), 0, 0, 0);
        PackageInfo app = pairs.isEmpty() ? null : McpScreenHost.pairs().info(pairs.iterator().next().pkg);
        TextView t = line(!on ? R.string.mcp_access_off : app != null ? R.string.common_ready : R.string.mcp_access_on, 18, 24, 600, TEXT);
        tx.addView(t, full());
        TextView i = line(on ? R.string.mcp_access_on_info : R.string.mcp_access_off_info, 14, 20, 400, TEXT2);
        if (on && app != null) i.setText(getString(R.string.mcp_ready_info, McpScreenHost.pairs().label(app)));
        tx.addView(i, below(2));
        r.addView(tx, weight1());
        return r;
    }

    /**
     * The version, the guide and the privacy policy (in the browser), and the licences of what is in the app: the fonts,
     * and the formulas' code from the shared part.
     */
    private void about() {
        LinearLayout c = column(this);
        TextView t = line(R.string.mcp_app_name, 20, 28, 600, TEXT);
        t.setAccessibilityHeading(true);
        c.addView(t, full());
        TextView v = line(0, 14, 20, 400, MUTED);
        v.setText(getString(R.string.check_agent_version, BuildInfo.VERSION));
        c.addView(v, full());
        LinearLayout g = card();
        g.setBackground(rounded(this, CARD2, 22));
        addToGroup(this, g, site(R.drawable.mcp_info, R.string.setup_help, Edition.GUIDE_URL), 56);
        addToGroup(this, g, site(R.drawable.mcp_shield, R.string.setup_privacy_policy, Edition.PRIVACY_URL), 56);
        c.addView(g, below(16));
        TextView l = line(R.string.setup_licences, 16, 22, 600, TEXT);
        l.setAccessibilityHeading(true);
        c.addView(l, below(20));
        StringBuilder sb = new StringBuilder();
        for (String f : new String[]{"fonts/OFL-Geist.txt", "third_party/jlatexmath-LICENSE.txt"}) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("──────── ").append(f.substring(f.lastIndexOf('/') + 1)).append(" ────────\n\n").append(asset(f));
        }
        TextView text = monoText(this, sb.toString(), 11, TEXT2);
        text.setTextIsSelectable(true);
        c.addView(text, below(10));
        bottomSheet(this, c).show();
    }

    /** A row that opens a web page, with its site under the title. */
    private View site(int icon, int title, String url) {
        return link(icon, ACCENT_TEXT, getString(title), Uri.parse(url).getHost(), v -> openLink(this, url));
    }

    private String asset(String path) {
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) { // (the build picks them: tools/editions.list)
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ notifications

    /** Android's question while it still shows one (after a second no it doesn't, without a word), else its settings. */
    private void fixNotices() {
        if (!noticesAllowed() && (!asked() || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
            askForNotices();
        } else {
            open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        render();
    }

}
