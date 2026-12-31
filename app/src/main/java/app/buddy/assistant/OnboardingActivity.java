package app.buddy.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * First-run guide: one step per screen. Steps that happen elsewhere (Android settings, the browser for
 * sign-in) are detected when the user comes back.
 */
public class OnboardingActivity extends Screen implements Account.Listener {
    /** The steps, in order (saved by number). ACCESS and SAFETY are the full Buddy's: the other apps pass over them. */
    static final int WELCOME = 0, BRAIN = 1, ACCESS = 2, AGENTS = 3, BACKGROUND = 4, SAFETY = 5, TRY = 6;
    private static final int LAST = TRY;

    private ScrollView scroll;
    /** The page, which FullOnboarding draws into too. */
    LinearLayout body;
    private LinearLayout bottom;
    /** How far the guide is: a bar for each step, filled up to this one. */
    private LinearLayout progress;
    private Button skip;
    private int step;
    /** How often the user went to switch phone control on from here: FullOnboarding helps more after the first time. */
    int accessTries;
    private boolean stuckOpen;
    /** The agents fewer people have are shown too (kept, as every tap draws the page again). */
    private boolean moreAgents;
    /** After Back, stay on the (possibly done) step until the user moves on themselves. */
    private boolean noAutoAdvance;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Prefs.onboardVersion(this) < 2) {
            // 1.x saved its step with the old numbering (it had Termux steps): resume at Accessibility instead
            if (Prefs.onboardStep(this) > BRAIN) Prefs.setOnboardStep(this, ACCESS);
            Prefs.setOnboardVersion(this, 2);
        }
        step = Math.min(Prefs.onboardStep(this), LAST);
        while (!has(step)) step++;
        // opened again from Settings after setup was done: from the choice of agent, not the last step
        if (state == null && getIntent().getBooleanExtra("again", false)) {
            step = BRAIN;
            Prefs.setOnboardStep(this, BRAIN);
            noAutoAdvance = true; // a step that's done already waits for Continue the first time
        }

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 4), dp(this, 4));
        progress = row(this);
        progress.setPaddingRelative(0, 0, dp(this, 4), 0);
        top.addView(progress, weight1());
        skip = button(this, getString(R.string.onboarding_skip_action), false);
        skip.setContentDescription(getString(R.string.onboarding_skip_setup));
        skip.setBackgroundResource(ripple(this, false));
        skip.setTextColor(TEXT2);
        skip.setOnClickListener(v -> confirmSheet(this, getString(R.string.onboarding_skip_title),
                getString(R.string.onboarding_skip_text), getString(R.string.onboarding_skip_action), false, this::finishGuide));
        top.addView(skip);
        root.addView(top, full());

        scroll = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 24), dp(this, 16), dp(this, 24), dp(this, 24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        bottom = column(this);
        bottom.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 16));
        root.addView(bottom, full());
        setContentView(root);
        syncBack();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        Account.addListener(this);
        for (String a : wanted(this)) Account.of(a).refresh(this);
        render();
        checkAdvance();
    }

    @Override
    protected void onPause() {
        Account.removeListener(this);
        super.onPause();
    }

    @Override
    public void onAccountChanged() {
        if (isFinishing() || isDestroyed()) return;
        render();
        checkAdvance();
    }

    private void goBack() {
        if (step <= WELCOME) return;
        noAutoAdvance = true;
        go(step - 1);
    }

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (step > WELCOME) goBack();
        else super.onBackPressed();
    }

    private Object backCallback;
    private boolean backOn;

    /** On Android 13+ Back comes through a callback, wanted only while there is a step to go back to. */
    private void syncBack() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        boolean want = step > WELCOME;
        if (want == backOn) return;
        backOn = want;
        if (backCallback == null) backCallback = (android.window.OnBackInvokedCallback) this::goBack;
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) backCallback;
        if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    // ------------------------------------------------------------- state

    static boolean done(Context c, int step) {
        switch (step) {
            case ACCESS:
                return SetupState.accessibilityEnabled(c);
            case AGENTS:
                for (String a : wanted(c)) if (!SetupState.signedIn(c, a)) return false;
                return !Prefs.localSetup(c) || localServer() != null; // "Local model": its server too
            case BACKGROUND:
                return SetupState.batteryOk(c);
            default:
                return false;
        }
    }

    /** The user's own model server that OpenCode can use (the first one), or null. */
    static Providers.P localServer() {
        for (Providers.P p : Providers.forAgent("opencode")) if (p.local()) return p;
        return null;
    }

    static String[] wanted(Context c) {
        String a = Prefs.agents(c);
        if ("both".equals(a)) return new String[]{"claude", "codex"};
        return new String[]{Account.known(a) ? a : "claude"};
    }

    /**
     * Has this app that step? Buddy Code has the battery one only once a schedule or a rule needs it (after a restore,
     * say): there is none on a first run, and the first one made asks for it then (OnDemandUi).
     */
    private static boolean has(int step) {
        if (Edition.ON_DEMAND_SERVICE && step == BACKGROUND) return SetupState.needed(BuddyApp.context(), SetupState.BATTERY);
        return step != ACCESS && step != SAFETY || Edition.full() != null;
    }

    /** The step's number for the user, who sees only the steps this app has: WELCOME is 0. */
    private static int number(int step) {
        int n = 0;
        for (int i = BRAIN; i <= step; i++) if (has(i)) n++;
        return n;
    }

    /** To that step, or past it, forward or back, when this app doesn't have it. */
    void go(int s) {
        while (!has(s)) s += s > step ? 1 : -1;
        if (s > step) noAutoAdvance = false;
        step = Math.max(WELCOME, Math.min(LAST, s));
        Prefs.setOnboardStep(this, step);
        syncBack();
        stuckOpen = false;
        render();
        scroll.scrollTo(0, 0);
        checkAdvance();
    }

    /** If the current step is already done, show the check briefly and move on. */
    private void checkAdvance() {
        if (noAutoAdvance || !done(this, step)) return;
        final int at = step;
        body.postDelayed(() -> {
            if (step == at && done(this, at) && !isFinishing()) go(at + 1);
        }, 900);
    }

    void finishGuide() {
        Prefs.setOnboarded(this, true);
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    // ------------------------------------------------------------ render

    void render() {
        body.removeAllViews();
        bottom.removeAllViews();
        progress();
        // (at the end there is nothing left to skip; it keeps its place, so the page doesn't jump)
        skip.setVisibility(step == LAST ? View.INVISIBLE : View.VISIBLE);
        boolean ok = done(this, step);
        FullFeatures full = Edition.full();
        if (full == null || !full.onboardingPage(this, step, ok)) switch (step) {
            case WELCOME:
                welcome();
                break;
            case BRAIN:
                brain();
                break;
            case AGENTS:
                agents(ok);
                break;
            case BACKGROUND:
                background(ok);
                break;
            case TRY:
                tryIt();
                break;
            default:
                break;
        }
        if (ok && step != WELCOME && step != BRAIN && step != TRY) {
            Button next = button(this, getString(R.string.onboarding_continue), true);
            next.setOnClickListener(v -> {
                noAutoAdvance = false;
                go(step + 1);
            });
            bottom.addView(big(next), full());
        }
    }

    private void progress() {
        progress.removeAllViews();
        if (step == WELCOME) return;
        int at = number(step), of = number(LAST);
        progress.setContentDescription(getString(R.string.onboarding_progress, at, of));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int i = 1; i <= of; i++) {
            View bar = new View(this);
            bar.setBackground(rounded(this, i <= at ? ACCENT : CARD2, 2));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(this, 4), 1);
            if (i > 1) p.setMarginStart(dp(this, 6));
            progress.addView(bar, p);
        }
    }

    private void welcome() {
        LinearLayout c = column(this);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPaddingRelative(0, dp(this, 8), 0, 0);
        View tile = new View(this);
        tile.setBackgroundResource(R.drawable.welcome_logo);
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(OnboardingActivity.this, 24));
            }
        });
        c.addView(tile, new LinearLayout.LayoutParams(dp(this, 88), dp(this, 88)));
        TextView t = title(this, getString(R.string.onboarding_welcome_title), 30);
        t.setLetterSpacing(-0.02f);
        t.setAccessibilityHeading(true);
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(0, dp(this, 22), 0, dp(this, 6));
        c.addView(t);
        TextView s = text(this, getString(R.string.onboarding_welcome_text), 16, TEXT2);
        s.setGravity(Gravity.CENTER);
        c.addView(s);
        body.addView(c, full());
        LinearLayout list = column(this);
        list.setPaddingRelative(dp(this, 4), dp(this, 33), dp(this, 4), 0);
        bullet(list, R.drawable.ms_chat_bubble, getString(R.string.onboarding_welcome_ask_title),
                getString(R.string.onboarding_welcome_ask_text));
        bullet(list, R.drawable.ms_auto_awesome, getString(R.string.onboarding_welcome_plan_title),
                getString(R.string.onboarding_welcome_plan_text));
        bullet(list, R.drawable.ms_shield_person, getString(R.string.onboarding_welcome_control_title),
                getString(R.string.onboarding_welcome_control_text));
        body.addView(list, full());
        primary(getString(R.string.onboarding_get_started), v -> go(BRAIN));
        TextView time = text(this, getString(R.string.onboarding_welcome_time), 13, MUTED);
        time.setGravity(Gravity.CENTER);
        time.setPaddingRelative(0, dp(this, 12), 0, dp(this, 4));
        bottom.addView(time, full());
    }

    /**
     * Which plan does the user have? The three most have (one of them needs no account), and the rest under "More
     * agents"; one of those that is picked shows with the three while the rest is folded.
     */
    private void brain() {
        TextView title = title(this, getString(R.string.onboarding_plan_title), 26);
        title.setAccessibilityHeading(true);
        title.setPaddingRelative(0, dp(this, 8), 0, dp(this, 8));
        body.addView(title);
        body.addView(text(this, getString(R.string.onboarding_plan_text), 15, TEXT2));
        String[][] opts = {
                {"claude", "Claude Code", getString(R.string.onboarding_plan_claude)},
                {"codex", "Codex", "ChatGPT"},
                {"opencode", "OpenCode", getString(R.string.onboarding_plan_opencode)},
                {"agy", "Antigravity", getString(R.string.onboarding_brain_agy)},
                {"grok", "Grok", getString(R.string.onboarding_brain_grok)},
                {"copilot", "Copilot", getString(R.string.onboarding_brain_copilot)},
                {"pi", "Pi", getString(R.string.onboarding_brain_pi)},
                {"vibe", "Mistral Vibe", getString(R.string.onboarding_brain_vibe)},
                {"muse", "Muse Code", getString(R.string.onboarding_brain_muse)},
                {"hermes", "Hermes", getString(R.string.onboarding_brain_hermes)},
                {"both", "Claude Code + Codex", getString(R.string.onboarding_brain_both)},
                // a model server of your own, driven by OpenCode (it needs no account)
                {"local", getString(R.string.onboarding_brain_local_title), getString(R.string.onboarding_brain_local)},
        };
        final int first = 3;
        String cur = Prefs.agents(this);
        if (Prefs.localSetup(this) && "opencode".equals(cur)) cur = "local";
        String name = opts[0][1];
        java.util.List<String> more = new java.util.ArrayList<>();
        for (int i = 0; i < opts.length; i++) {
            boolean on = opts[i][0].equals(cur);
            if (on) name = opts[i][1];
            if (i < first || on && !moreAgents) agentCard(opts[i], on, i == 0 ? 20 : 10);
            else more.add(opts[i][1]);
        }
        moreRow(more);
        if (moreAgents) for (int i = first; i < opts.length; i++) agentCard(opts[i], opts[i][0].equals(cur), 10);
        primary(getString(R.string.onboarding_continue_with, name), v -> go(ACCESS));
    }

    /** "More agents": opens the rest, whose names stand under it for whoever has one of those plans. */
    private void moreRow(java.util.List<String> names) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
        r.setMinimumHeight(dp(this, 52));
        r.setBackgroundResource(ripple(this, false));
        LinearLayout t = column(this);
        LinearLayout head = row(this);
        head.addView(title(this, getString(R.string.onboarding_more_agents), 15), weight1());
        if (!moreAgents) for (String a : new String[]{"agy", "grok", "copilot", "pi"}) {
            TextView tile = agentTile(this, a);
            tile.setTextSize(10);
            tile.setBackground(rounded(this, Theme.withAlpha(agentColor(a), 0x29), 9));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(this, 26), dp(this, 26));
            p.setMarginStart(dp(this, 4));
            head.addView(tile, p);
        }
        t.addView(head, full());
        if (!moreAgents) {
            TextView in = text(this, android.text.TextUtils.join(", ", names), 13, MUTED);
            in.setPaddingRelative(0, dp(this, 4), 0, 0);
            t.addView(in);
        }
        r.addView(t, weight1());
        ImageView arrow = icon(this, moreAgents ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, MUTED, 22);
        ((LinearLayout.LayoutParams) arrow.getLayoutParams()).setMarginStart(dp(this, 12));
        r.addView(arrow);
        r.setOnClickListener(v -> {
            moreAgents = !moreAgents;
            render();
        });
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 10);
        body.addView(r, p);
    }

    /** One choice, {id, name, what it needs}. */
    private void agentCard(String[] o, boolean on, int top) {
        final boolean local = "local".equals(o[0]);
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        r.setBackground(outlined(this, CARD, 20, on ? ACCENT : CARD, 2));
        if ("both".equals(o[0])) {
            LinearLayout two = row(this);
            TextView a = agentTile(this, "claude");
            a.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 28), dp(this, 40)));
            two.addView(a);
            TextView b = agentTile(this, "codex");
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(this, 28), dp(this, 40));
            bp.setMarginStart(dp(this, 2));
            two.addView(b, bp);
            r.addView(two);
        } else if (local) {
            r.addView(icon(this, R.drawable.ms_terminal, ACCENT_TEXT, 28),
                    new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        } else {
            r.addView(agentTile(this, o[0]));
        }
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        Flow tr = new Flow(this, 8); // (its tag goes under a long name)
        tr.addView(title(this, o[1], 16));
        if ("claude".equals(o[0])) {
            TextView tag = monoText(this, getString(R.string.onboarding_recommended), 11, ACCENT_TEXT);
            tag.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
            tag.setBackground(rounded(this, ACCENT_SOFT, 6));
            tr.addView(tag);
        }
        if (Account.known(o[0]) && Account.of(o[0]).freeTier()) tr.addView(freeTag(this));
        t.addView(tr, full());
        TextView needs = text(this, o[2], 13, TEXT2);
        needs.setPaddingRelative(0, dp(this, 2), 0, 0);
        t.addView(needs);
        r.addView(t, weight1());
        r.addView(radio(on));
        r.setSelected(on);
        r.setOnClickListener(v -> {
            Prefs.setLocalSetup(this, local);
            Prefs.setAgents(this, local ? "opencode" : o[0]);
            Prefs.setBackend(this, local ? "opencode" : Account.known(o[0]) ? o[0] : "claude");
            render();
        });
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        body.addView(r, p);
    }

    private void agents(boolean ok) {
        // (OpenCode needs no sign-in: its free models work as they are)
        boolean free = "opencode".equals(Prefs.agents(this));
        // "Local model" with OpenCode ready: what is left is the server, not an install
        boolean server = !ok && Prefs.localSetup(this) && SetupState.signedIn(this, "opencode");
        boolean toInstall = false; // (an install to wait for, or to help with)
        for (String a : wanted(this)) toInstall |= !SetupState.installed(this, a);
        if (server) header(R.drawable.ms_dns, getString(R.string.onboarding_add_server_title), getString(R.string.onboarding_add_server_text), false);
        else header(R.drawable.ms_terminal, ok ? getString(R.string.onboarding_agents_done_title)
                        : free ? getString(R.string.signin_install, agentNames()) : getString(R.string.onboarding_agents_title),
                ok && "both".equals(Prefs.agents(this)) ? getString(R.string.onboarding_agents_done_both)
                        : free ? getString(ok ? R.string.signin_agent_ready : R.string.signin_install_sub_opencode, agentNames())
                        : getString(ok ? R.string.onboarding_agents_done : R.string.onboarding_agents_text, agentNames()), ok);
        boolean first = true;
        for (String a : wanted(this)) {
            Account acc = Account.of(a);
            boolean installed = SetupState.installed(this, a), signed = SetupState.signedIn(this, a);
            boolean installing = acc.step == Account.Step.INSTALLING;
            LinearLayout card = column(this);
            card.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
            card.setBackground(rounded(this, CARD, 16));
            LinearLayout r = row(this);
            r.addView(agentTile(this, a));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 12), 0, 0, 0);
            t.addView(title(this, acc.name(), 15));
            t.addView(single(monoText(this, signed ? (acc.connectsInTerminal() ? getString(R.string.onboarding_agent_ready,
                    acc.plan.isEmpty() ? getString(R.string.onboarding_agent_free_models) : acc.planLabel())
                    : acc.email.isEmpty() ? getString(R.string.onboarding_agent_signed_in)
                    : getString(R.string.onboarding_agent_signed_in_as, acc.email))
                    : getString(installing ? R.string.onboarding_agent_installing : installed
                    ? R.string.onboarding_agent_installed : R.string.onboarding_agent_not_installed), 12,
                    signed ? OK : MUTED)));
            r.addView(t, weight1());
            if (signed) r.addView(icon(this, R.drawable.ms_check, OK, 22));
            card.addView(r, full());
            if (installing && !signed) {
                LinearLayout.LayoutParams sp = full();
                sp.topMargin = dp(this, 14);
                card.addView(new UpdateSheet.Status(this, acc, null), sp);
            } else if (!signed) {
                TextView how = text(this, acc.step == Account.Step.ERROR ? acc.detail
                        : installed ? getString(acc.claude() ? R.string.onboarding_agent_sign_in_claude : acc.opencode()
                        ? R.string.onboarding_agent_checking_opencode : acc.agy() ? R.string.onboarding_agent_sign_in_agy
                        : acc.grok() ? R.string.onboarding_agent_sign_in_grok
                        : acc.copilot() ? R.string.onboarding_agent_sign_in_copilot
                        : acc.pi() ? R.string.onboarding_agent_sign_in_pi
                        : acc.vibe() ? R.string.onboarding_agent_sign_in_vibe
                        : acc.muse() ? R.string.onboarding_agent_sign_in_muse
                        : acc.hermes() ? R.string.onboarding_agent_sign_in_hermes : R.string.onboarding_agent_sign_in_codex)
                        : Ui.downloadNote(this, getString(acc.claude() ? R.string.onboarding_agent_download_claude
                        : acc.opencode() ? R.string.onboarding_agent_download_opencode
                        : acc.agy() ? R.string.onboarding_agent_download_agy
                        : acc.grok() ? R.string.onboarding_agent_download_grok
                        : acc.copilot() ? R.string.onboarding_agent_download_copilot
                        : acc.pi() ? R.string.onboarding_agent_download_pi
                        : acc.vibe() ? R.string.onboarding_agent_download_vibe
                        : acc.muse() ? R.string.onboarding_agent_download_muse
                        : acc.hermes() ? R.string.onboarding_agent_download_hermes
                        : R.string.onboarding_agent_download_codex)), 14,
                        acc.step == Account.Step.ERROR ? ERR : MUTED);
                how.setPaddingRelative(0, dp(this, 10), 0, dp(this, 10));
                card.addView(how);
                if (!(installed && acc.opencode())) {
                    Button b = button(this, installed ? getString(acc.claude() ? R.string.onboarding_sign_in_claude
                            : acc.agy() ? R.string.onboarding_sign_in_google : acc.grok() ? R.string.onboarding_sign_in_grok
                            : acc.copilot() ? R.string.signin_with_github : acc.pi() || acc.hermes() ? R.string.signin_connect_provider
                            : acc.vibe() ? R.string.signin_with_mistral : acc.muse() ? R.string.signin_with_meta
                            : R.string.onboarding_sign_in_chatgpt)
                            : getString(R.string.onboarding_install_agent, acc.name()), first);
                    b.setOnClickListener(v -> {
                        if (installed) startActivity(new Intent(this, SignInActivity.class).putExtra("agent", a));
                        else acc.askInstall(this);
                    });
                    card.addView(b, wrap());
                    first = false;
                }
            }
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(this, 12);
            body.addView(card, p);
        }
        if (Prefs.localSetup(this)) localServerCard();
        if (!ok) {
            if (toInstall) note(getString(R.string.onboarding_agents_wifi));
            stuck(getString(R.string.onboarding_stuck_sign_in_q), getString(R.string.onboarding_stuck_sign_in_a),
                    toInstall ? getString(R.string.onboarding_stuck_install_q) : null, getString(R.string.onboarding_stuck_install_a));
        }
    }

    /** "Local model": the user's own server, added in the sheet every service is (the guide goes on once it's saved). */
    private void localServerCard() {
        Providers.P p = localServer();
        // a server saved before "Local model" was picked: OpenCode's chats use it from now on, unless the user
        // chose another default for OpenCode themselves
        if (p != null && Prefs.agentDefault(this, "opencode").isEmpty()) {
            Prefs.setAgentDefault(this, "opencode", Providers.ref(p, p.defaultModel()));
            ChatHub.get(this).changed();
        }
        LinearLayout card = column(this);
        card.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        card.setBackground(rounded(this, CARD, 16));
        LinearLayout r = row(this);
        r.addView(icon(this, R.drawable.ms_terminal, ACCENT_TEXT, 28), new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, 0, 0);
        t.addView(title(this, getString(R.string.onboarding_local_server_title), 15));
        t.addView(single(monoText(this, p == null ? getString(R.string.onboarding_local_server_none)
                : getString(R.string.onboarding_local_server_added, p.name), 12, p == null ? MUTED : OK)));
        r.addView(t, weight1());
        if (p != null) r.addView(icon(this, R.drawable.ms_check, OK, 22));
        card.addView(r, full());
        if (p == null) {
            TextView how = text(this, getString(R.string.onboarding_local_server_text), 14, MUTED);
            how.setPaddingRelative(0, dp(this, 10), 0, dp(this, 10));
            card.addView(how);
            Button b = button(this, getString(R.string.onboarding_local_server_add), SetupState.signedIn(this, "opencode"));
            b.setOnClickListener(v -> ServiceEditor.add(this, "Ollama", saved -> {
                render();
                checkAdvance();
            }));
            card.addView(b, wrap());
        }
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, 12);
        body.addView(card, lp);
    }

    private void background(boolean ok) {
        header(R.drawable.ms_build_circle, getString(R.string.onboarding_background_title),
                getString(ok ? R.string.onboarding_background_done : R.string.onboarding_background_text), ok);
        if (!ok) {
            primary(getString(R.string.onboarding_allow), v -> startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
            secondary(getString(R.string.onboarding_skip_for_now), v -> go(SAFETY));
        }
    }

    /** The ending of a guide without phone control; with it, FullOnboarding tries a first task on the phone's screen. */
    private void tryIt() {
        if (done(this, AGENTS)) ending(getString(R.string.onboarding_try_next, agentNames()));
        else header(R.drawable.ms_build_circle, getString(R.string.main_setup_title), // (no chat runs without its agent)
                getString(R.string.main_setup_next, leftName(AGENTS)), false);
        leftRows();
        primary(getString(R.string.onboarding_go_to_chats), v -> finishGuide());
    }

    /** The last page's header: "all set" only when no step was skipped. */
    void ending(String sub) {
        boolean all = left().isEmpty();
        header(R.drawable.ms_chat_bubble, getString(all ? R.string.onboarding_try_title : R.string.setup_step_try_title), sub, all);
    }

    /** The steps this app has that aren't done (chat only leaves phone control out) and this phone can do. */
    private java.util.List<Integer> left() {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        FullFeatures full = Edition.full();
        for (int s : new int[]{ACCESS, AGENTS, BACKGROUND}) {
            if (!has(s) || done(this, s)) continue;
            if (s == ACCESS && full.extraPermissions(this).length == 0) continue;
            if (s == BACKGROUND && !SetupState.grantable(this, SetupState.BATTERY)) continue;
            out.add(s);
        }
        return out;
    }

    /** Its name, as the Chats header says what comes next. */
    private String leftName(int s) {
        if (s == ACCESS) return SetupState.step(0);
        if (s == BACKGROUND) return SetupState.step(3);
        for (String a : wanted(this)) if (!SetupState.installed(this, a)) return SetupState.step(1);
        for (String a : wanted(this)) if (!SetupState.signedIn(this, a)) return SetupState.step(2);
        return getString(R.string.onboarding_local_server_title); // ("Local model" without its server)
    }

    /** On the last page: what was skipped, each a tap away. */
    void leftRows() {
        java.util.List<Integer> left = left();
        if (left.isEmpty()) return;
        TextView h = sectionLabel(this, getString(R.string.walk_left_title));
        h.setPaddingRelative(0, dp(this, 24), 0, dp(this, 8));
        body.addView(h);
        LinearLayout g = rowGroup(this, CARD, 16);
        for (int s : left) g.addView(linkRow(this, leftName(s), null, null, v -> go(s)), full());
        body.addView(g, full());
    }

    // ------------------------------------------------------------ pieces (FullOnboarding builds its pages with them too)

    void header(int iconRes, String title, String sub, boolean ok) {
        FrameLayout ic = new FrameLayout(this);
        ic.setBackground(oval(ok ? Theme.withAlpha(OK, 0x2E) : ACCENT_SOFT));
        ic.addView(icon(this, ok ? R.drawable.ms_check : iconRes, ok ? OK : ACCENT_TEXT, 28),
                new FrameLayout.LayoutParams(dp(this, 28), dp(this, 28), Gravity.CENTER));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(this, 56), dp(this, 56));
        ip.topMargin = dp(this, 8);
        body.addView(ic, ip);
        TextView t = title(this, title, 26);
        t.setAccessibilityHeading(true);
        t.setPaddingRelative(0, dp(this, 18), 0, dp(this, 6));
        body.addView(t);
        body.addView(text(this, sub, 16, TEXT2));
    }

    void note(String s) {
        TextView t = text(this, s, 14, MUTED);
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 14);
        body.addView(t, p);
    }

    private void numbered(String[] lines) {
        LinearLayout box = column(this);
        box.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 14));
        box.setBackground(rounded(this, CARD, 16));
        for (int i = 0; i < lines.length; i++) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.TOP);
            r.setPaddingRelative(0, dp(this, 10), 0, 0);
            TextView n = monoText(this, String.valueOf(i + 1), 12, ACCENT_TEXT);
            n.setTypeface(mono(this, 600));
            n.setGravity(Gravity.CENTER);
            n.setBackground(outlined(this, 0x00000000, 11, ACCENT, 2));
            r.addView(n, new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));
            TextView t = text(this, lines[i], 15, TEXT);
            t.setPaddingRelative(dp(this, 12), dp(this, 1), 0, 0);
            r.addView(t, weight1());
            box.addView(r, full());
        }
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 18);
        body.addView(box, p);
    }

    private void bullet(LinearLayout list, int iconRes, String title, String sub) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.TOP);
        r.setPaddingRelative(0, dp(this, 11), 0, dp(this, 11));
        r.addView(icon(this, iconRes, ACCENT_TEXT, 24));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 16), 0, 0, 0);
        t.addView(title(this, title, 16));
        TextView s = text(this, sub, 14, TEXT2);
        s.setPaddingRelative(0, dp(this, 2), 0, 0);
        t.addView(s);
        r.addView(t, weight1());
        list.addView(r, full());
    }

    private void statusLine(String what, boolean on) {
        LinearLayout r = row(this);
        r.setPaddingRelative(0, dp(this, 14), 0, 0);
        r.addView(dot(this, on ? OK : CARD2, 10));
        TextView t = text(this, what + (on ? ": allowed" : ": not yet"), 15, on ? TEXT : MUTED);
        t.setPaddingRelative(dp(this, 10), 0, 0, 0);
        r.addView(t);
        body.addView(r, full());
    }

    void stuck(String q1, String a1, String q2, String a2) {
        stuck(q1, a1, q2, a2, null);
    }

    /** action: a button the answers name, under them while the fold is open; null: none. */
    void stuck(String q1, String a1, String q2, String a2, Button action) {
        LinearLayout c = column(this);
        LinearLayout head = row(this);
        head.setPaddingRelative(0, dp(this, 10), 0, dp(this, 10));
        head.setMinimumHeight(dp(this, 44));
        head.setBackgroundResource(ripple(this, false));
        TextView h = title(this, getString(R.string.onboarding_stuck), 14);
        h.setTextColor(ACCENT_TEXT);
        head.addView(h, weight1());
        head.addView(icon(this, stuckOpen ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, ACCENT_TEXT, 20));
        head.setOnClickListener(v -> {
            stuckOpen = !stuckOpen;
            render();
        });
        c.addView(folds(head, stuckOpen), full());
        if (stuckOpen) {
            qa(c, q1, a1);
            if (q2 != null) qa(c, q2, a2);
            if (action != null) {
                LinearLayout.LayoutParams ap = wrap();
                ap.topMargin = dp(this, 10);
                c.addView(action, ap);
            }
        }
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 18);
        body.addView(c, p);
    }

    private void qa(LinearLayout c, String q, String a) {
        TextView qt = title(this, q, 14);
        qt.setPaddingRelative(0, dp(this, 6), 0, dp(this, 2));
        c.addView(qt);
        c.addView(text(this, a, 14, MUTED));
    }

    View radio(boolean on) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(outlined(this, 0x00000000, 11, on ? ACCENT : MUTED, 2));
        if (on) {
            View in = new View(this);
            in.setBackground(oval(ACCENT));
            f.addView(in, new FrameLayout.LayoutParams(dp(this, 10), dp(this, 10), Gravity.CENTER));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));
        return f;
    }

    void primary(String label, View.OnClickListener l) {
        Button b = button(this, label, true);
        b.setOnClickListener(l);
        bottom.addView(big(b), full());
    }

    void secondary(String label, View.OnClickListener l) {
        Button b = button(this, label, false);
        b.setBackgroundResource(ripple(this, false));
        b.setTextColor(TEXT);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 4);
        bottom.addView(big(b), p);
    }

    /** Across the page, 54dp high; a label that doesn't fit takes a second line. */
    private Button big(Button b) {
        b.setSingleLine(false);
        b.setMaxLines(2);
        b.setTextSize(15);
        b.setMinHeight(dp(this, 54));
        b.setMinimumHeight(dp(this, 54));
        return b;
    }

    String agentNames() {
        String a = Prefs.agents(this);
        return "both".equals(a) ? getString(R.string.onboarding_agent_names_both) : Account.nameOf(a);
    }

    private void openUrl(String url) {
        Ui.openLink(this, url);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        render();
        checkAdvance();
    }
}
