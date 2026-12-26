package app.buddy.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * Install an agent (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral Vibe or Muse Code) in Buddy's
 * built-in Linux and sign in: one button, approve in the browser, done. OpenCode needs no sign-in for its free models;
 * from 2.3 on it signs in to an OpenCode account here and takes an OpenCode Go key (OpenCodeGo). Its other providers
 * are connected in Buddy's terminal. Mistral Vibe takes an API key pasted here; Muse Code a Meta account or a key.
 */
public class SignInActivity extends Screen implements Account.Listener {
    private LinearLayout body, bottom;
    private Account acc;
    private String openedUrl;
    private boolean pasteOpen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        acc = Account.of(getIntent().getStringExtra("agent"));
        // (where Buddy can't read the page's code off the screen, the user brings it: the field for it is open)
        if (!Edition.FULL && !Edition.localScreen()) pasteOpen = true;
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.signin_back));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        root.addView(top, full());
        ScrollView scroll = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 24), dp(this, 8), dp(this, 24), dp(this, 24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        bottom = column(this);
        bottom.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 16));
        root.addView(bottom, full());
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        Account.addListener(this);
        if (acc.step == Account.Step.CHECKING || acc.step == Account.Step.SIGNED_OUT
                || acc.step == Account.Step.SIGNED_IN || acc.step == Account.Step.NEED_INSTALL) {
            acc.refresh(this);
        }
        render();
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
    }

    /** Pi's Claude sign-in waiting for the page's code: the state it ends with, and what takes the code. */
    private String piState;
    private java.util.function.Consumer<String> piCode;

    /** Coming back from the browser with the code copied: use it. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && piCode != null && piState != null) { // Pi's sign-in to Claude: the same kind of code
            try {
                ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z0-9_\\-]{16,}#"
                            + java.util.regex.Pattern.quote(piState)).matcher(clip.getItemAt(0).coerceToText(this));
                    if (m.find()) piCode.accept(m.group());
                }
            } catch (Exception ignored) {
            }
            return;
        }
        if (!hasFocus || !acc.waitingForCode()) return;
        try {
            ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                String code = acc.findCode(clip.getItemAt(0).coerceToText(this));
                if (code != null) acc.submit(code);
            }
        } catch (Exception ignored) {
        }
    }

    private void render() {
        body.removeAllViews();
        bottom.removeAllViews();
        switch (acc.step) {
            case CHECKING:
                header(R.drawable.ms_terminal, acc.name(), getString(R.string.signin_checking), false);
                spinnerRow();
                break;
            case NEED_INSTALL:
                header(R.drawable.ms_terminal, getString(R.string.signin_install, acc.name()), getString(acc.claude()
                        ? R.string.signin_install_sub_claude
                        : acc.opencode() ? R.string.signin_install_sub_opencode
                        : acc.agy() ? R.string.signin_install_sub_agy
                        : acc.grok() ? R.string.signin_install_sub_grok
                        : acc.copilot() ? R.string.signin_install_sub_copilot
                        : acc.pi() ? R.string.signin_install_sub_pi
                        : acc.vibe() ? R.string.signin_install_sub_vibe
                        : acc.muse() ? R.string.signin_install_sub_muse
                        : acc.hermes() ? R.string.signin_install_sub_hermes
                        : R.string.signin_install_sub_codex), false);
                note(Ui.downloadNote(this, getString(acc.claude() ? R.string.signin_install_size_claude
                        : acc.opencode() ? R.string.signin_install_size_opencode
                        : acc.agy() ? R.string.signin_install_size_agy
                        : acc.grok() ? R.string.signin_install_size_grok
                        : acc.copilot() ? R.string.signin_install_size_copilot
                        : acc.pi() ? R.string.signin_install_size_pi
                        : acc.vibe() ? R.string.signin_install_size_vibe
                        : acc.muse() ? R.string.signin_install_size_muse
                        : acc.hermes() ? R.string.signin_install_size_hermes
                        : R.string.signin_install_size_codex)));
                primary(getString(R.string.signin_install, acc.name()), v -> acc.install(this));
                break;
            case INSTALLING:
                header(R.drawable.ms_terminal, getString(acc.updating ? R.string.signin_updating : R.string.signin_installing),
                        acc.updating ? acc.detail : acc.name(), false);
                LinearLayout.LayoutParams up = full();
                up.topMargin = dp(this, 20);
                body.addView(new UpdateSheet.Status(this, acc, null), up);
                note(getString(R.string.signin_install_wait));
                // (the same with Cancel, as from a chat's agent chip)
                if (acc.updating) secondary(getString(R.string.agent_update_show), v -> UpdateSheet.show(this, acc.agent));
                break;
            case REMOVING:
                header(R.drawable.ms_terminal, getString(R.string.account_removing, acc.name()), acc.detail, false);
                spinnerRow();
                break;
            case SIGNED_OUT:
                if (acc.opencode()) {
                    openCodeReady();
                    break;
                }
                if (acc.pi()) {
                    piProviders(false);
                    break;
                }
                if (acc.hermes()) {
                    hermesProviders(false);
                    break;
                }
                if (acc.vibe()) { // a Mistral account (Vibe's own browser sign-in, which gets a key), or a key pasted here
                    header(R.drawable.ms_shield_person, getString(R.string.signin_title_vibe), getString(R.string.signin_sub_vibe), false);
                    primary(getString(R.string.signin_with_mistral), v -> acc.startLogin(this));
                    secondary(getString(R.string.signin_other_device), v -> acc.startLogin(this, true));
                    secondary(getString(R.string.signin_api_key), v -> keySheet());
                    break;
                }
                if (acc.muse()) { // a Meta account (a device code, as Grok's), or a Meta API key pasted here
                    header(R.drawable.ms_shield_person, getString(R.string.signin_title_muse), getString(R.string.signin_sub_muse), false);
                    primary(getString(R.string.signin_with_meta), v -> acc.startLogin(this));
                    secondary(getString(R.string.signin_other_device), v -> acc.startLogin(this, true));
                    secondary(getString(R.string.signin_api_key), v -> keySheet());
                    break;
                }
                header(R.drawable.ms_shield_person, getString(acc.claude() ? R.string.signin_title_claude
                                : acc.agy() ? R.string.signin_title_google : acc.grok() ? R.string.signin_title_grok
                                : acc.copilot() ? R.string.signin_title_github : R.string.signin_title_chatgpt),
                        getString(acc.claude() ? R.string.signin_sub_claude : acc.agy() ? R.string.signin_sub_agy
                                : acc.grok() ? R.string.signin_sub_grok : acc.copilot() ? R.string.signin_sub_copilot
                                : R.string.signin_sub_chatgpt), false);
                primary(getString(acc.claude() ? R.string.signin_with_claude : acc.agy() ? R.string.signin_with_google
                        : acc.grok() ? R.string.signin_with_grok : acc.copilot() ? R.string.signin_with_github
                        : R.string.signin_with_chatgpt), v -> acc.startLogin(this));
                // Copilot's sign-in already shows its code and link, for this device or another one
                if (!acc.copilot()) secondary(getString(acc.pastesCode() || acc.grok() ? R.string.signin_other_device
                        : R.string.signin_with_code), v -> {
                    pasteOpen = true;
                    acc.startLogin(this, true);
                });
                if (acc.claude()) secondary(getString(R.string.signin_token), v -> tokenSheet()); // issue #19
                // a key at another service, or a server of your own: added like any connection
                if (acc.claude() || "codex".equals(acc.agent)) secondary(getString(R.string.signin_api_key),
                        v -> startActivity(new Intent(this, AddConnectionActivity.class)
                                .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.KEYS)));
                break;
            case WAITING_BROWSER:
                if (acc.url == null) {
                    header(R.drawable.ms_shield_person, getString(R.string.signin_sign_in), getString(R.string.signin_starting), false);
                    spinnerRow();
                    break;
                }
                if (acc.remote) {
                    remoteSignIn();
                    break;
                }
                openBrowserOnce();
                header(R.drawable.ms_shield_person, getString(R.string.signin_approve_title), acc.vibe()
                        ? getString(R.string.signin_approve_vibe) : acc.grok() || acc.opencode()
                        || acc.muse() ? getString(acc.grok() || acc.muse() ? R.string.signin_approve_grok
                                : R.string.signin_approve_opencode, acc.userCode == null ? "…" : acc.userCode) : getString(acc.toClaude()
                        ? R.string.signin_approve_claude : acc.agy() ? R.string.signin_approve_agy : R.string.signin_approve_codex), false);
                primary(getString(R.string.signin_open_again), v -> {
                    openedUrl = null;
                    openBrowserOnce();
                });
                if (acc.pastesCode()) pasteBox();
                // OpenCode's code works on any device: the same sign-in, shown as its code and link
                if (acc.opencode()) secondary(getString(R.string.signin_other_device), v -> {
                    acc.remote = true;
                    render();
                });
                secondary(getString(android.R.string.cancel), v -> acc.cancelLogin());
                break;
            case FINISHING:
                header(R.drawable.ms_shield_person, getString(R.string.signin_signing_in), getString(R.string.signin_finishing), false);
                spinnerRow();
                break;
            case SIGNED_IN:
                if (acc.opencode()) {
                    openCodeReady();
                    break;
                }
                if (acc.pi()) {
                    piProviders(true);
                    break;
                }
                if (acc.hermes()) {
                    hermesProviders(true);
                    break;
                }
                boolean keyOnly = (acc.claude() || "codex".equals(acc.agent)) && acc.apiKey && !acc.planIn;
                header(R.drawable.ms_check, getString(keyOnly ? R.string.signin_key_only : R.string.signin_signed_in), (acc.email.isEmpty()
                        ? getString(R.string.signin_agent_ready, acc.name()) : acc.email)
                        + (acc.plan.isEmpty() ? "" : " · " + acc.planLabel()), true);
                versionNote();
                String usage = Usage.line(this, acc.agent);
                if (usage != null) note(usage);
                // Auto's free agents that say what's left (Copilot, Antigravity): the last numbers read, read again
                // in the background for next time
                for (FreeUsage.Gauge u : FreeUsage.gauges(this, acc.agent)) {
                    note(u.reset > 0 ? u.text + " · " + FreeUsage.resets(this, u.reset) : u.text);
                }
                if ("copilot".equals(acc.agent) || "agy".equals(acc.agent)) FreeUsage.refresh(this, false, null);
                boolean keys = acc.claude() || "codex".equals(acc.agent);
                if (keys && acc.apiKey) { // chats can use the services' models; the plan, if signed in, stays for the rest
                    note(getString(acc.planIn ? R.string.signin_api_key_on_plan : R.string.signin_api_key_on, acc.name()));
                }
                if (acc.token) note(getString(R.string.signin_token_on));
                if (acc.vibe()) note(getString(acc.planIn ? R.string.signin_vibe_account : R.string.signin_key_saved_vibe));
                else if (acc.muse()) note(getString(acc.planIn ? R.string.signin_muse_account : R.string.signin_key_saved_muse));
                primary(getString(R.string.signin_done), v -> finish());
                updateButton();
                // another key in place of this one (Muse signed in with its Meta account has no key to change)
                if (acc.vibe() || acc.muse() && !acc.planIn) secondary(getString(R.string.signin_key_change), v -> keySheet());
                // only when it runs on services: the button goes to the one it uses (not back to the list it came from)
                if (keys && acc.apiKey) secondary(getString(R.string.signin_api_keys), v -> services());
                // signed in through the GitHub CLI only: that sign-in is GitHub's (Settings > GitHub), not Copilot's
                if (acc.copilot() && acc.viaGh) note(getString(R.string.signin_copilot_via_gh));
                else if (acc.planIn || acc.token || !keys) {
                    secondary(getString(R.string.signin_sign_out), v -> confirmSheet(this, getString(R.string.signin_sign_out_title, acc.name()),
                            getString(R.string.signin_sign_out_text, acc.name()), getString(R.string.signin_sign_out), true,
                            () -> acc.logout(this)));
                } else { // services only: the plan can be added for voice and the rest
                    secondary(getString(acc.claude() ? R.string.signin_with_claude : R.string.signin_with_chatgpt),
                            v -> acc.startLogin(this));
                }
                break;
            case ERROR:
                header(R.drawable.ms_error, getString(R.string.signin_error_title), acc.detail, false);
                primary(getString(R.string.signin_try_again), v -> {
                    acc.step = Account.Step.CHECKING;
                    acc.refresh(this);
                    render();
                });
                if (!acc.errorDetail.isEmpty()) { // what the installer itself said, for a bug report
                    final String raw = acc.errorDetail;
                    secondary(getString(R.string.signin_details), v -> {
                        v.setVisibility(View.GONE);
                        TextView t = monoText(this, raw, 12, MUTED);
                        t.setTextIsSelectable(true);
                        LinearLayout.LayoutParams p = full();
                        p.topMargin = dp(this, 14);
                        body.addView(t, p);
                    });
                }
                break;
        }
        // an installed agent can be removed here, whether or not it's signed in; not while a task is under way
        if (acc.step == Account.Step.SIGNED_OUT || acc.step == Account.Step.SIGNED_IN) removeLink();
    }

    /**
     * The last line of the scrolling part: remove this agent, after asking. Quiet and apart, as it's not what someone
     * comes here for; the sheet that asks is red.
     */
    private void removeLink() {
        TextView t = title(this, getString(R.string.signin_remove, acc.name()), 14);
        t.setTextColor(MUTED);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(this, 48));
        t.setBackgroundResource(ripple(this, false));
        t.setOnClickListener(v -> {
            String next = acc.agent.equals(Prefs.backend(this)) ? acc.nextReady(this) : null;
            // (only the user removes one: agents that may tap Buddy's screens can't press it)
            confirmSheet(this, getString(R.string.signin_remove_title, acc.name()), getString(R.string.signin_remove_text, acc.name())
                            + (next == null ? "" : "\n\n" + getString(R.string.signin_remove_default, Account.nameOf(next))),
                    getString(R.string.api_keys_remove), true, true, () -> {
                        if (!acc.uninstall(this)) Toast.makeText(this, getString(R.string.signin_remove_later, acc.name()), Toast.LENGTH_LONG).show();
                    });
        });
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 32);
        body.addView(t, p);
    }

    /**
     * OpenCode is installed: its free models need no sign-in. From 2.3 on, an OpenCode account (Go's and Zen's models)
     * signs in here, and an OpenCode Go key goes to OpenCode from its sheet (OpenCodeGo). Other providers are connected
     * with `opencode auth login` in the terminal. At most four buttons at the bottom (they sit outside the scrolling
     * part): connecting a provider is a link in the text.
     */
    private void openCodeReady() {
        boolean free = acc.plan.isEmpty() || "free models".equals(acc.plan); // Account's marker, not display text
        boolean signs = acc.signsInOpencode();
        String sub = acc.consoleIn && signs ? getString(R.string.signin_opencode_signed_in, acc.consoleLabel.isEmpty()
                ? acc.name() : acc.consoleLabel) : free ? getString(R.string.signin_opencode_free)
                : getString(R.string.signin_opencode_connected, acc.plan);
        if (acc.consoleIn && signs && !free) sub += "\n" + getString(R.string.signin_opencode_connected, acc.plan);
        header(R.drawable.ms_check, getString(R.string.signin_opencode_ready), sub, true);
        if (signs && acc.goIn) note(getString(R.string.go_key_on));
        if (signs) note(getString(R.string.signin_opencode_account_note));
        else if (acc.oldOpencode() || !acc.version.isEmpty()) note(getString(R.string.signin_opencode_needs_update));
        // (what opens is `opencode auth login`; nothing else in Buddy removes a provider, so that command is named)
        note(getString(R.string.signin_opencode_connect_short)
                + (free ? "" : " " + getString(R.string.signin_opencode_remove, "opencode auth logout")));
        Runnable connect = () -> { // (a Zen key may come: Auto keeps to marked-free models until the next check)
            Prefs.setOpencodeFreeOnly(this, false);
            startActivity(new Intent(this, TerminalActivity.class)
                    .putExtra("run", acc.opencode2 ? "opencode auth login --standalone" : "opencode auth login"));
        };
        if (signs) link(getString(R.string.signin_connect_provider), connect);
        versionNote();
        primary(getString(R.string.signin_done), v -> finish());
        if (signs && !acc.consoleIn) secondary(getString(R.string.signin_opencode_sign_in), v -> acc.startLogin(this));
        if (signs) secondary(getString(acc.goBuddy ? R.string.go_key_change : R.string.go_key_add),
                v -> OpenCodeGo.sheet(this, () -> acc.refresh(this)));
        updateButton();
        if (!signs) secondary(getString(R.string.signin_connect_provider), v -> connect.run());
        else if (acc.consoleIn) secondary(getString(R.string.signin_opencode_sign_out), v -> confirmSheet(this,
                getString(R.string.signin_opencode_sign_out_title), getString(R.string.signin_opencode_sign_out_text),
                getString(R.string.signin_sign_out), true, () -> acc.logoutOpencode(this)));
    }

    /** A line of text that does something, in the scrolling part (where buttons at the bottom would be too many). */
    private void link(String label, Runnable onTap) {
        TextView t = title(this, label, 14);
        t.setTextColor(ACCENT_TEXT);
        t.setMinHeight(dp(this, 48));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackgroundResource(ripple(this, false));
        t.setOnClickListener(v -> onTap.run());
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 4);
        body.addView(t, p);
    }

    /** Pi has no models of its own: it signs in to a provider the user picks (their Claude, ChatGPT or Copilot plan, an
     *  API key) with /login in its own screen, which runs in Buddy's terminal. connected: one is there already. */
    private void piProviders(boolean ready) {
        // ready with no provider of its own: it's there for the services saved in Buddy, and can still get one
        boolean connected = ready && acc.planIn;
        header(connected ? R.drawable.ms_check : R.drawable.ms_shield_person,
                getString(connected ? R.string.signin_pi_ready : R.string.signin_pi_connect_title),
                connected ? getString(R.string.signin_pi_connected, acc.plan) : getString(R.string.signin_pi_connect_text), connected);
        note(getString(R.string.signin_pi_other_note, "/login")
                + (connected ? " " + getString(R.string.signin_pi_remove_note, "/logout") : ""));
        if (ready && acc.apiKey) note(getString(connected ? R.string.signin_services_also : R.string.signin_api_key_on, acc.name()));
        versionNote();
        Runnable open = () -> startActivity(new Intent(this, TerminalActivity.class).putExtra("run", "pi"));
        if (ready) primary(getString(R.string.signin_done), v -> finish());
        // the plans Pi signs in to with a page and a code: here, without Pi's own screen (see PiSignIn)
        // (one it's signed in to already isn't offered again: /logout in Pi's own screen removes it)
        if (!acc.piPlan("anthropic")) {
            View.OnClickListener go = v -> piSheet("anthropic", "Claude");
            if (ready) secondary(getString(R.string.signin_pi_with, "Claude"), go);
            else primary(getString(R.string.signin_pi_with, "Claude"), go);
        }
        if (!acc.piPlan("openai-codex")) secondary(getString(R.string.signin_pi_with, "ChatGPT"), v -> piSheet("openai-codex", "ChatGPT"));
        if (!acc.piPlan("github-copilot"))
            secondary(getString(R.string.signin_pi_with, "GitHub Copilot"), v -> piSheet("github-copilot", "GitHub Copilot"));
        secondary(getString(R.string.signin_pi_other), v -> open.run()); // API keys and every other provider
        if (ready) updateButton();
    }

    /** Hermes, as Pi, has no models of its own: a ChatGPT plan here (a page and its code), an API key or another provider
     *  in its own setup, which runs in Buddy's terminal, or a service saved in Buddy. */
    private void hermesProviders(boolean ready) {
        boolean connected = ready && acc.planIn;
        header(connected ? R.drawable.ms_check : R.drawable.ms_shield_person,
                getString(connected ? R.string.signin_hermes_ready : R.string.signin_pi_connect_title),
                connected ? getString(R.string.signin_pi_connected, acc.plan) : getString(R.string.signin_hermes_connect_text), connected);
        if (ready && acc.apiKey) note(getString(connected ? R.string.signin_services_also : R.string.signin_api_key_on, acc.name()));
        versionNote();
        if (ready) primary(getString(R.string.signin_done), v -> finish());
        boolean chatgpt = connected && acc.plan.contains("ChatGPT"), claude = connected && acc.plan.contains("Claude");
        // the page opens here and Buddy comes back by itself (Claude's code is read off its page), or ChatGPT's code for
        // another device
        if (!chatgpt) {
            View.OnClickListener go = v -> acc.startHermesLogin(this, "chatgpt", false);
            if (ready) secondary(getString(R.string.signin_with_chatgpt), go);
            else primary(getString(R.string.signin_with_chatgpt), go);
        }
        if (!claude) secondary(getString(R.string.signin_with_claude), v -> acc.startHermesLogin(this, "claude", false));
        if (!chatgpt) secondary(getString(R.string.signin_hermes_chatgpt_code), v -> acc.startHermesLogin(this, "chatgpt", true));
        if (!ready) secondary(getString(R.string.signin_api_key), v -> startActivity(new Intent(this, AddConnectionActivity.class)
                .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.KEYS)));
        secondary(getString(R.string.signin_hermes_other), v ->
                startActivity(new Intent(this, TerminalActivity.class).putExtra("run", "hermes model")));
        if (ready) updateButton();
        if (connected) secondary(getString(R.string.signin_sign_out), v -> confirmSheet(this,
                getString(R.string.signin_sign_out_title, acc.name()), getString(R.string.signin_hermes_sign_out_text),
                getString(R.string.signin_sign_out), true, () -> acc.logout(this)));
    }

    /** Orange or grey, for a button that is there already. */
    private void look(Button b, boolean primary) {
        b.setTextColor(primary ? ON_ACCENT : TEXT);
        b.setBackground(rounded(this, primary ? ACCENT : CARD2, 14));
    }

    /** A code to type on a page, large, in a panel of its own. */
    private TextView codeCard(int bg) {
        TextView code = monoText(this, "", 34, TEXT);
        code.setTypeface(mono(this, 600));
        code.setLetterSpacing(0.08f);
        code.setTextIsSelectable(true);
        code.setGravity(Gravity.CENTER);
        code.setPaddingRelative(dp(this, 12), dp(this, 18), dp(this, 12), dp(this, 18));
        code.setBackground(rounded(this, bg, 16));
        return code;
    }

    private LinearLayout.LayoutParams piGap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }

    /** Signs Pi in to a plan: the page and its code, or the page and a field for the code it shows (Claude). */
    private void piSheet(String provider, String name) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.signin_pi_with, name), 18));
        TextView status = text(this, getString(R.string.signin_pi_starting), 14, MUTED);
        c.addView(status, piGap(8));
        TextView code = codeCard(BG);
        code.setVisibility(View.GONE);
        c.addView(code, piGap(10));
        android.widget.Button openPage = button(this, getString(R.string.signin_pi_open_page), true);
        openPage.setVisibility(View.GONE);
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        op.topMargin = dp(this, 16);
        c.addView(openPage, op);
        android.widget.EditText paste = new android.widget.EditText(this);
        Ui.caret(paste);
        paste.setHint(R.string.signin_pi_paste_hint);
        paste.setHintTextColor(MUTED);
        paste.setTextColor(TEXT);
        paste.setSingleLine(true);
        paste.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        paste.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        paste.setVisibility(View.GONE);
        c.addView(paste, piGap(10));
        // grey until there is a code to send: mostly Buddy takes it by itself, and the page comes first
        android.widget.Button sendCode = button(this, getString(R.string.signin_pi_send_code), false);
        sendCode.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        sp.topMargin = dp(this, 10);
        c.addView(sendCode, sp);
        paste.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            public void afterTextChanged(android.text.Editable e) {
                boolean typed = !e.toString().trim().isEmpty();
                look(sendCode, typed);
                look(openPage, !typed);
            }
        });
        android.app.Dialog d = bottomSheet(this, protect(c));
        final PiSignIn[] run = new PiSignIn[1];
        d.setOnDismissListener(x -> {
            piCode = null;
            piState = null;
            ScreenLayer screen = BuddyCore.get().localScreen();
            if (screen != null) screen.stopCodeWatch();
            if (run[0] != null) run[0].cancel();
        });
        d.show();
        try {
            run[0] = PiSignIn.start(this, provider, new PiSignIn.Listener() {
                @Override
                public void link(String url, String shown) {
                    // Claude's page ends with "code#state": the state is in the page's address
                    java.util.regex.Matcher st = java.util.regex.Pattern.compile("[?&]state=([A-Za-z0-9_\\-]+)").matcher(url);
                    if (shown == null && st.find()) piState = st.group(1);
                    runOnUiThread(() -> {
                        status.setText(shown != null ? getString(R.string.signin_pi_enter_code) : getString(R.string.signin_pi_copy_code));
                        if (shown != null) {
                            code.setText(shown);
                            code.setVisibility(View.VISIBLE);
                        }
                        openPage.setVisibility(View.VISIBLE);
                        openPage.setOnClickListener(v -> {
                            if (shown != null) { // the page wants it typed: it's on the clipboard
                                getSystemService(android.content.ClipboardManager.class)
                                        .setPrimaryClip(android.content.ClipData.newPlainText("code", shown));
                            }
                            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                        });
                    });
                }

                @Override
                public void wantsCode() {
                    runOnUiThread(() -> {
                        paste.setVisibility(View.VISIBLE);
                        sendCode.setVisibility(View.VISIBLE);
                        java.util.function.Consumer<String> take = got -> {
                            if (got.isEmpty() || !sendCode.isEnabled()) return;
                            piCode = null; // once
                            paste.setText(got);
                            sendCode.setEnabled(false);
                            status.setText(R.string.signin_pi_checking);
                            new Thread(() -> run[0].send(got)).start();
                        };
                        piCode = take; // copied on the page, back here: it goes by itself (see onWindowFocusChanged)
                        // or straight from Anthropic's page, as Claude Code's own sign-in does: Buddy reads the screen
                        ScreenLayer screen = BuddyCore.get().localScreen();
                        if (screen != null && piState != null) screen.watchForCode(java.util.regex.Pattern.compile(
                                "[A-Za-z0-9_\\-]{16,}#" + java.util.regex.Pattern.quote(piState)), got -> {
                            take.accept(got);
                            // back to Buddy, where the sheet says how it went
                            startActivity(new Intent(SignInActivity.this, SignInActivity.class).putExtra("agent", acc.agent)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                        });
                        sendCode.setOnClickListener(v -> take.accept(paste.getText().toString().trim()));
                    });
                }

                @Override
                public void done(String error) {
                    // Pi's own word on it, whatever the run printed
                    String check;
                    try {
                        check = Linux.exec(SignInActivity.this, "pi auth check --provider " + provider + " 2>&1", 60);
                    } catch (Exception e) {
                        check = String.valueOf(e.getMessage());
                    }
                    final boolean ready = java.util.regex.Pattern.compile("(?m)^ready\\s*$").matcher(check).find();
                    final String why = error != null ? error : check.replaceAll("\\[exit \\d+\\]", "").trim();
                    runOnUiThread(() -> {
                        if (ready) {
                            d.setOnDismissListener(null);
                            d.dismiss();
                            android.widget.Toast.makeText(SignInActivity.this, getString(R.string.signin_pi_signed_in, name),
                                    android.widget.Toast.LENGTH_LONG).show();
                            acc.refresh(SignInActivity.this);
                        } else {
                            status.setText(getString(R.string.signin_pi_failed, why)); // Pi's own words
                            openPage.setVisibility(View.GONE);
                            sendCode.setVisibility(View.GONE);
                            paste.setVisibility(View.GONE);
                        }
                    });
                }
            });
        } catch (Exception e) {
            status.setText(getString(R.string.signin_pi_failed, String.valueOf(e.getMessage())));
        }
    }

    /** The installed version, and what the last update did. */
    private void versionNote() {
        if (!acc.updateNote.isEmpty()) {
            note(acc.updateNote);
            // (what the update itself printed last, under the plain sentence)
            if (acc.updateFailed && !acc.updateOutput.isEmpty()) {
                TextView o = monoText(this, acc.updateOutput, 12, MUTED);
                o.setTextIsSelectable(true);
                LinearLayout.LayoutParams p = full();
                p.topMargin = dp(this, 8);
                body.addView(o, p);
            }
        }
        else if (!acc.version.isEmpty()) note(acc.oldOpencode() ? getString(R.string.signin_version_old_opencode, acc.version)
                : getString(R.string.signin_version, acc.name(), acc.version));
    }

    private void updateButton() {
        secondary(getString(acc.oldOpencode() ? R.string.signin_update_opencode2 : R.string.signin_check_updates),
                v -> { // (one agent's update at a time, whichever screen it was asked from: see Account.update)
                    if (!AgentUpdates.start(this, acc.agent)) Toast.makeText(this, getString(R.string.agent_update_later, acc.name()), Toast.LENGTH_LONG).show();
                });
    }

    /** Sign in on another device: show the link (and Codex's, Grok's or Copilot's code) to use anywhere; nothing opens
     *  here. Copilot always signs in so: GitHub's page wants its code typed. */
    private void remoteSignIn() {
        final String link = acc.url;
        if (acc.pastesCode()) {
            header(R.drawable.ms_shield_person, getString(R.string.signin_other_device),
                    getString(acc.agy() ? R.string.signin_remote_agy : R.string.signin_remote_claude), false);
        } else if (acc.vibe()) { // its link carries all it needs: no code to show
            header(R.drawable.ms_shield_person, getString(R.string.signin_other_device), getString(R.string.signin_remote_vibe), false);
        } else {
            header(R.drawable.ms_shield_person, getString(acc.grok() || acc.muse() ? R.string.signin_other_device
                            : R.string.signin_enter_code),
                    getString(acc.grok() ? R.string.signin_remote_grok : acc.muse() ? R.string.signin_remote_muse
                            : acc.copilot() ? R.string.signin_remote_copilot
                            : acc.opencode() ? R.string.signin_remote_opencode : R.string.signin_remote_codex), false);
            TextView code = codeCard(CARD);
            code.setText(acc.userCode == null ? "…" : acc.userCode);
            LinearLayout.LayoutParams cp = full();
            cp.topMargin = dp(this, 20);
            body.addView(code, cp);
            Button copyCode = button(this, getString(R.string.signin_copy_code), false);
            copyCode.setOnClickListener(v -> copy(acc.userCode, getString(R.string.signin_code_copied)));
            LinearLayout.LayoutParams ccp = wrap();
            ccp.topMargin = dp(this, 8);
            body.addView(copyCode, ccp);
            // Codex's and GitHub's codes work for 15 minutes; Grok, OpenCode and Muse Code don't say how long theirs do
            if (!acc.grok() && !acc.opencode() && !acc.muse()) {
                TextView exp = text(this, getString(R.string.signin_code_expiry), 13, MUTED);
                exp.setPaddingRelative(0, dp(this, 6), 0, 0);
                body.addView(exp);
            }
        }
        TextView l = monoText(this, link, 13, ACCENT_TEXT);
        l.setTextIsSelectable(true);
        l.setMaxLines(acc.pastesCode() ? 1 : 2); // (a long address nobody reads: it's copied or shared)
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        l.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, 20);
        body.addView(l, lp);
        Flow btns = new Flow(this, 8); // (a long translation goes to the next line)
        // where the code has to come back here, the link is what to take along: the other agents finish by themselves
        Button copyLink = button(this, getString(R.string.signin_copy_link), acc.pastesCode());
        copyLink.setOnClickListener(v -> copy(link, getString(R.string.signin_link_copied)));
        btns.addView(copyLink);
        Button share = button(this, getString(R.string.signin_share), false);
        share.setOnClickListener(v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null)));
        btns.addView(share);
        Button here = button(this, getString(R.string.signin_open_here), false);
        here.setOnClickListener(v -> {
            // GitHub's page asks for the code: have it ready to paste
            if (acc.copilot()) copy(acc.userCode, getString(R.string.signin_code_copied));
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
            } catch (Exception e) {
                Toast.makeText(this, R.string.signin_no_browser, Toast.LENGTH_SHORT).show();
            }
        });
        btns.addView(here);
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(this, 10);
        body.addView(btns, bp);
        if (acc.pastesCode()) pasteBox();
        secondary(getString(android.R.string.cancel), v -> acc.cancelLogin());
    }

    private void copy(String s, String toast) {
        if (s == null) return;
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(getString(R.string.signin_clip_label), s));
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
    }

    private void openBrowserOnce() {
        String u = acc.url;
        if (u == null || u.equals(openedUrl)) return;
        openedUrl = u;
        ScreenLayer screen = BuddyCore.get().localScreen();
        if (screen != null) screen.watchForLoginCode();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.signin_no_browser_page, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * The field for the page's code. In the browser on this phone it's the way out when Buddy doesn't take the code by
     * itself, folded under its heading; on another device the code can only come this way: always open.
     */
    private void pasteBox() {
        LinearLayout c = column(this);
        if (acc.remote) {
            c.addView(title(this, getString(R.string.signin_paste_then), 15), full());
        } else {
            LinearLayout head = row(this);
            head.setMinimumHeight(dp(this, 44));
            head.setBackgroundResource(ripple(this, false));
            TextView h = title(this, getString(R.string.signin_paste_instead), 14);
            h.setTextColor(ACCENT_TEXT);
            head.addView(h, weight1());
            head.addView(icon(this, pasteOpen ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, ACCENT_TEXT, 20));
            head.setOnClickListener(v -> {
                pasteOpen = !pasteOpen;
                render();
            });
            c.addView(head, full());
        }
        if (acc.remote || pasteOpen) {
            if (!acc.remote) c.addView(text(this, getString(acc.agy() ? R.string.signin_paste_help_agy : R.string.signin_paste_help), 14, MUTED));
            LinearLayout r = row(this);
            r.setPaddingRelative(0, dp(this, 10), 0, 0);
            EditText et = new EditText(this);
            Ui.caret(et);
            et.setHint(R.string.signin_code_hint);
            et.setHintTextColor(MUTED);
            et.setTextColor(TEXT);
            et.setTypeface(mono(this, 400));
            et.setTextSize(14);
            et.setSingleLine(true);
            et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
            et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
            r.addView(et, weight1());
            Button go = button(this, getString(R.string.signin_use_code), true);
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
            gp.setMarginStart(dp(this, 8));
            r.addView(go, gp);
            go.setOnClickListener(v -> {
                if (!acc.submit(et.getText().toString())) {
                    Toast.makeText(this, R.string.signin_start_again, Toast.LENGTH_SHORT).show();
                }
            });
            c.addView(r, full());
        }
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 18);
        body.addView(c, p);
    }

    /**
     * Claude Code or Codex with an API key (and, for a compatible service, its base URL) instead of the plan. Billed to
     * the key's account; the key stays in Buddy's private storage.
     */
    /** A token from `claude setup-token`, pasted (issue #19): for someone who has the token but not the sign-in. */
    private void tokenSheet() {
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(R.string.signin_token_title), 18));
        TextView info = text(this, getString(R.string.signin_token_info), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 6), 0, dp(this, 12));
        c.addView(info);
        final android.widget.EditText et = new android.widget.EditText(this);
        Ui.caret(et);
        et.setHint("sk-ant-oat01-…");
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        et.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        c.addView(et, full());
        final TextView wrong = text(this, getString(R.string.signin_token_wrong), 13, ERR);
        wrong.setPaddingRelative(0, dp(this, 8), 0, 0);
        wrong.setVisibility(View.GONE);
        c.addView(wrong);
        Button save = button(this, getString(R.string.api_keys_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        final android.app.Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String t = et.getText().toString().trim();
            if (!Account.looksLikeToken(t)) {
                wrong.setVisibility(View.VISIBLE);
                return;
            }
            d.dismiss();
            acc.useToken(this, t);
        });
        d.show();
    }

    /**
     * An API key for Mistral Vibe or Muse Code, pasted: where to make one (the provider's page), the field, Save. The
     * key goes to the agent's own file in Buddy's Linux (Account.useKey); what the agent says if it refuses it is shown
     * as it said it.
     */
    private void keySheet() {
        final boolean vibe = acc.vibe();
        final String page = vibe ? "https://chat.mistral.ai/code/extensions" : "https://dev.meta.ai/";
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(vibe ? R.string.signin_key_title_vibe : R.string.signin_key_title_muse), 18));
        TextView info = text(this, getString(vibe ? R.string.signin_key_info_vibe : R.string.signin_key_info_muse), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 6), 0, dp(this, 8));
        c.addView(info);
        Button get = button(this, getString(R.string.signin_key_get), false);
        get.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
            } catch (Exception e) {
                Toast.makeText(this, R.string.signin_no_browser, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams gp = wrap();
        gp.bottomMargin = dp(this, 12);
        c.addView(get, gp);
        final EditText et = new EditText(this);
        Ui.caret(et);
        et.setHint(R.string.signin_key_hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        et.setSingleLine(true);
        // a password field: the key isn't shown, and keyboards don't learn it
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        et.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        c.addView(et, full());
        final TextView wrong = text(this, getString(R.string.signin_key_wrong), 13, ERR);
        wrong.setPaddingRelative(0, dp(this, 8), 0, 0);
        wrong.setVisibility(View.GONE);
        c.addView(wrong);
        Button save = button(this, getString(R.string.api_keys_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        final android.app.Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String k = et.getText().toString().trim();
            if (!Account.looksLikeKey(k)) {
                wrong.setVisibility(View.VISIBLE);
                return;
            }
            d.dismiss();
            acc.useKey(this, k, error -> {
                if (error != null) runOnUiThread(() -> Toast.makeText(this, getString(R.string.signin_key_failed, error),
                        Toast.LENGTH_LONG).show());
            });
        });
        d.show();
    }

    /** The services saved in Buddy: listed, and added, on Settings → Agents and models. */
    private void services() {
        // the service this agent's chats use by default has a screen of its own; else the list
        String d = Models.agentDefault(acc.agent);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^@([a-z0-9-]+)/").matcher(d == null ? "" : d);
        if (m.find() && Providers.find(m.group(1)) != null) {
            startActivity(new Intent(this, ConnectionActivity.class).putExtra("id", m.group(1)));
            return;
        }
        startActivity(new Intent(this, SetupActivity.class).putExtra("page", "agents"));
    }

    // ------------------------------------------------------------ pieces

    private void header(int iconRes, String title, String sub, boolean ok) {
        FrameLayout ic = new FrameLayout(this);
        ic.setBackground(oval(ok ? Theme.withAlpha(OK, 0x2E) : ACCENT_SOFT));
        ic.addView(icon(this, iconRes, ok ? OK : ACCENT_TEXT, 28),
                new FrameLayout.LayoutParams(dp(this, 28), dp(this, 28), Gravity.CENTER));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(this, 56), dp(this, 56));
        ip.topMargin = dp(this, 8);
        body.addView(ic, ip);
        TextView t = title(this, title, 26);
        t.setPaddingRelative(0, dp(this, 18), 0, dp(this, 6));
        body.addView(t);
        body.addView(text(this, sub, 16, MUTED));
    }

    private void spinnerRow() {
        LinearLayout r = row(this);
        r.setPaddingRelative(0, dp(this, 20), 0, 0);
        r.addView(spinner(this, 22));
        body.addView(r, full());
    }

    private void note(String s) {
        TextView t = text(this, s, 14, MUTED);
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, 14);
        body.addView(t, p);
    }

    private void primary(String label, View.OnClickListener l) {
        Button b = button(this, label, true);
        b.setOnClickListener(l);
        bottom.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52)));
    }

    private void secondary(String label, View.OnClickListener l) {
        Button b = button(this, label, false);
        b.setBackgroundResource(ripple(this, false));
        b.setTextColor(TEXT);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        p.topMargin = dp(this, 4);
        bottom.addView(b, p);
    }
}
