package app.buddy.assistant;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Settings: a menu (the setup card, then one row per page) and, with the extra "page", one of its pages: agents and
 * models, bubble and chat, voice, safety and approvals, background and automation, tools and connections,
 * appearance, backup and about. One long screen of everything had become hard to find anything on.
 */
public class SetupActivity extends Screen implements Account.Listener, RemoteSession.Listener, SshServer.Listener,
        CodexRemote.Listener, Browser.Listener, Connections.Listener {
    private ScrollView scroll;
    private LinearLayout list;
    /** Setup card open state; null = automatic (open until all steps are done). */
    private Boolean setupOpen;
    /** The page shown (see pages()); null: the menu. */
    private String page;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = getIntent().getStringExtra("page");
        if (state == null && getIntent().getBooleanExtra("phoneControl", false)) {
            getWindow().getDecorView().post(() -> {
                FullFeatures full = Edition.full();
                if (full != null && Screen.foreground == this) full.phoneControl(this, true);
            });
        }
        build();
    }

    private void build() {
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        if (page != null) { // a page: Back and its name on top, no tabs below
            LinearLayout top = row(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
            android.widget.ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
            back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
            back.setOnClickListener(v -> finish());
            top.addView(back);
            TextView t = title(this, pageTitle(), 18);
            t.setPaddingRelative(dp(this, 6), 0, 0, 0);
            top.addView(t, weight1());
            root.addView(top, full());
        }
        scroll = new ScrollView(this);
        list = column(this);
        list.setPaddingRelative(0, dp(this, 12), 0, dp(this, 24));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        if (page == null) root.addView(bottomNav(this, NAV_SETTINGS, ChatHub.get(this).runningCount()), full());
        setContentView(root);
    }

    /** ElevenLabs' sign-in ended while the user was away (on its approval page): shown once they're back, if still so. */
    private static String elevenPending;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) elevenBack();
    }

    /**
     * Back from ElevenLabs' approval page, which put the new key on the clipboard (readable now, with Buddy in front):
     * taken; else what the sign-in said, if it ended meanwhile.
     */
    private void elevenBack() {
        if (ElevenLabs.takeFromClipboard(this)) {
            elevenPending = null;
            android.widget.Toast.makeText(this, R.string.voice_elevenlabs_signed_in, android.widget.Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        String err = elevenPending;
        elevenPending = null;
        if (err != null) ElevenLabs.stopExpecting(); // (seen: a key copied from here on is the user's own business)
        if (err != null && !isFinishing() && !ElevenLabs.signedIn(this)) messageSheet(this, getString(R.string.voice_elevenlabs_not_signed_in),
                err, getString(R.string.voice_elevenlabs_paste_key), false, this::elevenKeySheet);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AssistActivity.syncButtons(this); // (back from picking the assistant app in Android's settings)
        if (isFinishing()) return;
        Account.addListener(this);
        if (GitHub.login == null && Linux.installed(this)) GitHub.refresh(this); // for the GitHub row, next time it's drawn
        RemoteSession.addListener(this);
        SshServer.addListener(this);
        CodexRemote.addListener(this);
        Browser.addListener(this);
        Connections.addListener(this);
        Account.CLAUDE.refreshIfStale(this);
        Account.CODEX.refreshIfStale(this);
        Account.OPENCODE.refreshIfStale(this);
        Account.AGY.refreshIfStale(this);
        Account.GROK.refreshIfStale(this);
        Account.COPILOT.refreshIfStale(this);
        Account.PI.refreshIfStale(this);
        Account.VIBE.refreshIfStale(this);
        Account.HERMES.refreshIfStale(this);
        Account.MUSE.refreshIfStale(this);
        render();
        if (page == null) homeLines();
    }

    @Override
    protected void onPause() {
        Account.removeListener(this);
        RemoteSession.removeListener(this);
        SshServer.removeListener(this);
        CodexRemote.removeListener(this);
        Browser.removeListener(this);
        Connections.removeListener(this);
        pkMain.removeCallbacks(pkTick);
        super.onPause();
    }

    @Override
    public void onRemoteChanged() {
        if ("tools".equals(page) && !isFinishing() && !isDestroyed()) render();
    }

    @Override
    public void onCodexRemoteChanged() {
        if ("tools".equals(page) && !isFinishing() && !isDestroyed()) render();
    }

    /** The browser's state as last shown: its tabs change often, and only the state matters here. */
    private String browserShown;

    @Override
    public void onBrowserChanged() {
        String now = Browser.state + Browser.detail + Browser.version(this);
        // (only the page that shows the browser: on the others nothing of it is drawn, and browserShown stays unset)
        if (!"background".equals(page) || now.equals(browserShown) || isFinishing() || isDestroyed()) return;
        render();
    }

    /** A connection's check ended or OpenRouter said its balance: the Agents and models page shows both. */
    @Override
    public void onConnectionsChanged() {
        if ("agents".equals(page) && !isFinishing() && !isDestroyed()) render();
    }

    @Override
    public void onSshChanged() {
        if ("tools".equals(page) && !isFinishing() && !isDestroyed()) render();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    /** Appearance changed on this screen: restyle everything in place, keeping the scroll position. */
    private static final int REQ_FACE = 1;

    private void pickFace() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), REQ_FACE);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.chat_no_app_for_action, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (Edition.PLAY && Edition.pairResult(this, code)) return;
        if (code != REQ_FACE || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            boolean ok, big = false;
            try {
                big = Face.save(this, uri);
                ok = true;
            } catch (Exception e) {
                ok = false;
            }
            final boolean saved = ok, tooBig = big;
            runOnUiThread(() -> {
                if (!saved) {
                    Toast.makeText(this, R.string.setup_face_unreadable, Toast.LENGTH_LONG).show();
                    return;
                }
                if (tooBig) Toast.makeText(this, R.string.setup_face_too_big, Toast.LENGTH_LONG).show();
                Prefs.setFace(this, "picture");
                faceChanged();
            });
        }).start();
    }

    /** The bubble, and these settings, show the face just picked. */
    void faceChanged() {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.faceChanged();
        if (!isFinishing() && !isDestroyed()) render();
    }

    private void themeChanged() {
        Theme.changed(this);
        rethemed();
        int y = scroll.getScrollY();
        build();
        render();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    /** One step of the setup card. */
    static final class Step {
        String title, body, action, action2;
        Boolean done;
        View.OnClickListener l, l2;
        /** The agent whose install is under way: how far it is shows in place of the body. */
        Account installing;
        /** The permission it asks for (SetupState's name for it), or null. */
        String permission;
    }

    void render() {
        if (isFinishing() || isDestroyed()) return;
        list.removeAllViews();
        pkMain.removeCallbacks(pkTick); // (Parakeet's row posts it again when it's shown)
        if (page == null) {
            menu();
            return;
        }
        switch (page) {
            case "agents":
                agentSection();
                break;
            case "bubble":
                fullRows("bubble page", list);
                break;
            case "voice":
                listeningSection();
                readAloudSection();
                assistSection();
                fullRows("voice", list);
                break;
            case "safety":
                safetySection();
                break;
            case "background":
                automationSection();
                browserSection();
                break;
            case "tools":
                connectionsSection();
                remoteSection(); // (plain switches come before what is set up in a terminal)
                phoneToolsSection();
                break;
            case "appearance":
                appearanceSection();
                break;
            default: // "about"
                aboutSection();
                break;
        }
    }

    /** {page, icon, title, what is on it}: the Settings pages. Only the full Buddy has a bubble to set up. */
    private List<Object[]> pages() {
        List<Object[]> out = new ArrayList<>(java.util.Arrays.asList(new Object[][]{
                {"agents", R.drawable.ms_auto_awesome, R.string.settings_agents, R.string.settings_agents_sub},
                {"bubble", R.drawable.ms_chat_bubble, R.string.settings_bubble, R.string.settings_bubble_sub},
                {"voice", R.drawable.ms_mic, R.string.setup_voice, R.string.settings_voice_sub},
                {"safety", R.drawable.ms_shield_person, R.string.settings_safety, R.string.settings_safety_sub},
                {"background", R.drawable.ms_layers, R.string.settings_background, R.string.settings_background_sub},
                {"tools", R.drawable.ms_build_circle, R.string.settings_tools, R.string.settings_tools_sub},
                {"appearance", R.drawable.ms_image, R.string.setup_appearance, R.string.settings_appearance_sub},
                {"about", R.drawable.ms_folder, R.string.settings_about, R.string.settings_about_sub},
        }));
        if (Edition.full() == null) out.removeIf(p -> "bubble".equals(p[0]));
        return out;
    }

    /**
     * What the full Buddy has at one place of these pages (FullFeatures.settingsRows names the places), into the card
     * or the page itself; nothing in the other apps.
     */
    private void fullRows(String place, LinearLayout into) {
        FullFeatures full = Edition.full();
        if (full != null) full.settingsRows(this, place, into);
    }

    private String pageTitle() {
        for (Object[] p : pages()) if (p[0].equals(page)) return getString((Integer) p[2]);
        return getString(R.string.setup_settings_title);
    }

    void refreshControl() {
        if (page == null) render();
    }

    /**
     * The Settings menu: phone control (in the full Buddy), what is left to set up, then the pages in three groups. Once
     * all is set up, that card goes under them: it still opens the guide.
     */
    private void menu() {
        list.addView(largeTitle(this, getString(R.string.setup_settings_title)), full());
        fullRows("phone control", list);
        setupDone = null;
        setupSection();
        menuGroup(R.string.settings_group_agents, "agents", "tools");
        menuGroup(R.string.settings_group_how, "bubble", "voice", "safety", "background");
        menuGroup(R.string.app_name, "appearance", "about");
        if (setupDone != null) {
            list.removeView(setupDone);
            list.addView(setupDone);
        }
    }

    private void menuGroup(int heading, String... ids) {
        LinearLayout g = section(getString(heading), 68);
        for (Object[] p : pages()) {
            final String id = (String) p[0];
            if (!java.util.Arrays.asList(ids).contains(id)) continue;
            String now = pageLine(id);
            FrameLayout tile = new FrameLayout(this);
            tile.setBackground(rounded(this, CARD2, 12));
            tile.addView(icon(this, (Integer) p[1], ACCENT_TEXT, 22), new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.CENTER));
            tile.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
            ListRow r = linkRow(this, getString((Integer) p[2]), now != null ? now : getString((Integer) p[3]), null,
                    v -> startActivity(new Intent(this, SetupActivity.class).putExtra("page", id)));
            g.addView(lead(r, tile));
            if ("background".equals(id)) backgroundRow = r;
            if ("about".equals(id)) aboutRow = r;
        }
    }

    /** How a page's settings stand, for its row in the menu; null: what is on the page says more. */
    private String pageLine(String id) {
        switch (id) {
            case "agents": {
                String agent = Prefs.backend(this), model = Models.agentDefault(agent);
                if (!SetupState.signedIn(this, agent)) return Account.nameOf(agent) + " · " + getString(R.string.agents_not_set_up);
                return Account.nameOf(agent) + (model.isEmpty() ? "" : " · " + Models.label(agent, model));
            }
            case "tools": {
                int servers = 0, paired = WatchLink.watches(this).size() + (WebDevices.on(this) ? WebDevices.devices(this).size() : 0);
                for (McpServers.S s : McpServers.all()) if (s.on) servers++;
                return getString(R.string.mcp_tools_count, toolCount()[0])
                        + (servers == 0 ? "" : " · " + getString(R.string.settings_servers_on, servers))
                        + (paired == 0 ? "" : " · " + getResources().getQuantityString(R.plurals.web_row_paired, paired, paired));
            }
            case "voice": {
                List<String> names = new ArrayList<>();
                for (String l : Prefs.voiceLangs(this).split(",")) names.add(Voice.languageName(l));
                return android.text.TextUtils.join(", ", names);
            }
            case "safety": {
                int on = rulesRunning();
                return on == 0 ? null : getString(R.string.settings_rules_on, on);
            }
            case "background":
                return backgroundLine;
            case "appearance":
                for (String[] m : Theme.modes(this)) if (m[0].equals(Prefs.themeMode(this))) return m[1];
                return null;
            case "about":
                return backupLine;
            default: // "bubble"
                return Edition.full() == null ? null : Edition.full().settingsLine(this, id);
        }
    }

    /** The two lines of the menu that take a moment (the helper is asked, Downloads is searched), and their rows. */
    private String backgroundLine, backupLine;
    private ListRow backgroundRow, aboutRow;

    private void homeLines() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            FullFeatures full = Edition.full();
            String bg = full == null ? null : full.settingsLine(app, "background");
            List<StorageActivity.BackupFile> files = StorageActivity.backups(app);
            String last = files.isEmpty() ? null : getString(R.string.backup_last, BackupActivity.day(this, files.get(0).time));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || backgroundRow == null) return;
                backgroundLine = bg;
                backupLine = last;
                backgroundRow.sub(bg != null ? bg : getString(R.string.settings_background_sub));
                aboutRow.sub(last != null ? last : getString(R.string.settings_about_sub));
            });
        }, "settings-lines").start();
    }

    /** How many notification rules can start an agent now: none while the switch above them is off. */
    private int rulesRunning() {
        int on = 0;
        if (Prefs.rulesOn(this)) for (Rules.Rule r : Rules.all(this)) if (r.on) on++;
        return on;
    }

    /** {phone tools that are on, all of them}. */
    private int[] toolCount() {
        int on = 0, all = 0;
        for (String[] g : ToolSwitch.groups(Tools.lent())) {
            for (int i = 1; i < g.length; i++) {
                all++;
                if (ToolSwitch.on(this, g[i])) on++;
            }
        }
        return new int[]{on, all};
    }

    /** The setup card, when all of it is done. */
    private View setupDone;

    /** The setup card: what is still to do before Buddy works, or that all of it is done. */
    private void setupSection() {
        FullFeatures full = Edition.full();
        boolean control = full != null && Prefs.accessWanted(this);
        boolean a11y = control && (SetupState.accessibilityEnabled(this) || SetupState.aside());
        String backend = Prefs.backend(this);
        Account acc = Account.of(backend);
        Step[] steps = new Step[5];

        if (control) { // (without it the card starts at the next one, below)
            steps[0] = full.accessStep(this);
            steps[0].permission = SetupState.A11Y;
        }

        boolean installed = SetupState.installed(this, backend);
        boolean signed = SetupState.signedIn(this, backend);
        String signText = acc.opencode()
                ? getString(signed ? R.string.setup_step_signin_opencode_done : R.string.setup_step_signin_opencode)
                : signed ? (acc.email.isEmpty() ? getString(R.string.setup_step_signin_done)
                : getString(R.string.setup_step_signin_done_email, acc.email))
                : getString(acc.claude() ? R.string.setup_step_signin_claude : acc.grok() ? R.string.setup_step_signin_grok
                : acc.copilot() ? R.string.setup_step_signin_copilot : acc.pi() ? R.string.setup_step_signin_pi
                : acc.vibe() ? R.string.setup_step_signin_vibe : acc.muse() ? R.string.setup_step_signin_muse
                : acc.hermes() ? R.string.setup_step_signin_hermes
                : R.string.setup_step_signin_codex);
        // Claude Code, Codex and Pi also run on a service saved in Buddy
        // a saved one this agent can't use: say so, and offer the agent that can
        Providers.P misfit = !signed && (acc.claude() || "codex".equals(backend)) ? Providers.mismatch(backend) : null;
        java.util.List<String> keyAgents = new java.util.ArrayList<>();
        if (misfit != null) {
            java.util.List<String> keys = new java.util.ArrayList<>(), fit = new java.util.ArrayList<>();
            for (Providers.P k : Providers.all()) if (!OnPhone.ID.equals(k.id)) keys.add(k.name);
            for (Account a : Account.ALL) {
                if (!Providers.forAgent(a.agent).isEmpty()) {
                    keyAgents.add(a.agent);
                    fit.add(a.name());
                }
            }
            signText += "\n\n" + getString(R.string.setup_step_signin_key_mismatch, acc.name(),
                    android.text.TextUtils.join(", ", keys), android.text.TextUtils.join(", ", fit));
        } else if (!signed && (acc.claude() || "codex".equals(backend) || acc.pi() || acc.hermes())) {
            signText += "\n\n" + getString(R.string.setup_step_signin_api_key);
        }
        // the default agent isn't signed in, but others are: making one of them the default is enough
        java.util.List<String> ready = new java.util.ArrayList<>();
        for (Account a : Account.ALL) if (!a.agent.equals(backend) && SetupState.signedIn(this, a.agent)) ready.add(a.agent);
        if (!signed && !ready.isEmpty() && misfit == null) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (String r : ready) names.add(Account.nameOf(r));
            signText += "\n\n" + getString(R.string.setup_step_signin_ready, android.text.TextUtils.join(", ", names));
        }
        // no key and no other agent ready: OpenCode's free models need no account at all
        boolean offerFree = !signed && misfit == null && ready.isEmpty() && !acc.opencode();
        if (offerFree) signText += "\n\n" + getString(R.string.setup_step_signin_free);
        // what can answer instead: the agents already ready, and those that can use the saved key
        java.util.List<String> choices = new java.util.ArrayList<>(signed ? new java.util.ArrayList<String>() : ready);
        for (String a : keyAgents) if (!choices.contains(a)) choices.add(a);
        if (offerFree) choices.add("opencode");
        steps[2] = step(getString(R.string.setup_step_signin_title), signText,
                installed ? signed : null, installed && !signed ? getString(R.string.setup_sign_in) : null,
                v -> openAgent(backend),
                choices.isEmpty() ? null : choices.size() == 1 ? getString(R.string.setup_use_agent, Account.nameOf(choices.get(0)))
                        : getString(R.string.setup_switch_default),
                v -> {
                    if (choices.size() == 1) useInstead(choices.get(0), misfit);
                    else switchDefaultSheet(choices, misfit);
                });

        // a saved key or server the default agent can't use: say so already here, with the agent that can, so nobody
        // installs an agent they then can't use with it
        String installText = installed ? getString(R.string.setup_step_install_done, acc.name())
                : acc.step == Account.Step.INSTALLING ? acc.detail
                : Ui.downloadNote(this, getString(acc.claude() ? R.string.setup_step_install_claude : acc.opencode()
                ? R.string.setup_step_install_opencode : acc.grok() ? R.string.setup_step_install_grok
                : acc.copilot() ? R.string.setup_step_install_copilot : acc.pi() ? R.string.setup_step_install_pi
                : acc.vibe() ? R.string.setup_step_install_vibe : acc.muse() ? R.string.setup_step_install_muse
                : acc.hermes() ? R.string.setup_step_install_hermes : acc.agy() ? R.string.signin_install_size_agy
                : R.string.setup_step_install_codex, acc.name()));
        boolean offerOther = !installed && misfit != null && !keyAgents.isEmpty() && acc.step != Account.Step.INSTALLING;
        if (offerOther) {
            java.util.List<String> keys = new java.util.ArrayList<>(), fit = new java.util.ArrayList<>();
            for (Providers.P k : Providers.all()) if (!OnPhone.ID.equals(k.id)) keys.add(k.name);
            for (String a : keyAgents) fit.add(Account.nameOf(a));
            installText += "\n\n" + getString(R.string.setup_step_signin_key_mismatch, acc.name(),
                    android.text.TextUtils.join(", ", keys), android.text.TextUtils.join(", ", fit));
        }
        steps[1] = step(getString(R.string.setup_step_install_title, acc.name()), installText,
                installed, installed || acc.step == Account.Step.INSTALLING ? null : getString(R.string.setup_install),
                v -> openAgent(backend),
                !offerOther ? null : keyAgents.size() == 1 ? getString(R.string.setup_use_agent, Account.nameOf(keyAgents.get(0)))
                        : getString(R.string.setup_switch_default),
                v -> {
                    if (keyAgents.size() == 1) useInstead(keyAgents.get(0), misfit);
                    else switchDefaultSheet(keyAgents, misfit);
                });
        if (acc.step == Account.Step.INSTALLING) steps[1].installing = acc;

        boolean buddyBg = SetupState.batteryOk(this);
        steps[3] = step(getString(R.string.setup_step_background_title), getString(buddyBg
                        ? R.string.setup_step_background_done : R.string.setup_step_background_body),
                buddyBg, buddyBg ? null : getString(R.string.setup_allow), v -> startActivity(new Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))),
                null, null);
        steps[3].permission = SetupState.BATTERY;

        boolean replied = Prefs.hadReply(this);
        int hint = control ? R.string.setup_step_try_body : R.string.main_empty_text;
        // with Phone control on, chats need its service as well, as at 2.9.1: the steps above come first
        if (!signed || control && !a11y) hint = R.string.setup_step_try_wait;
        if (replied) hint = control ? R.string.setup_step_try_done : R.string.signin_done;
        steps[4] = step(getString(R.string.setup_step_try_title), getString(hint),
                replied ? Boolean.TRUE : null, null, null, null, null);
        if (Edition.ON_DEMAND_SERVICE && !SetupState.needed(this, SetupState.BATTERY)) { // (nothing starts by itself yet)
            setupCard(new Step[]{steps[1], steps[2], steps[4]});
            return;
        }
        setupCard(control ? steps : java.util.Arrays.copyOfRange(steps, 1, steps.length));

    }

    /** Appearance: light or dark, the accent, the surface, Buddy's look and name, the agent's thinking in full or folded. */
    private void appearanceSection() {
        LinearLayout ap = card();
        ap.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 16));
        ap.addView(fieldLabel(getString(R.string.setup_theme_mode), null));
        ap.addView(segmented(this, Theme.modes(this), Prefs.themeMode(this), false, v -> {
            Prefs.setThemeMode(this, v);
            themeChanged();
        }), topGap(8));
        ap.addView(fieldLabel(getString(R.string.setup_accent), Theme.hex(Prefs.accent(this))), topGap(18));
        ap.addView(swatches(), topGap(10));
        ap.addView(fieldLabel(getString(R.string.setup_surface), null), topGap(18));
        ap.addView(segmented(this, Theme.surfaces(this), Prefs.surface(this), false, v -> {
            Prefs.setSurface(this, v);
            themeChanged();
        }), topGap(8));
        TextView sn = text(this, getString(R.string.setup_surface_note), 13, MUTED);
        ap.addView(sn, topGap(8));
        // Buddy's look: the drawn face, or a picture the user picks (issue #10)
        boolean own = Face.picture(this) != null;
        ap.addView(fieldLabel(getString(R.string.setup_face), null), topGap(18));
        LinearLayout fr = row(this);
        fr.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout ft = new FrameLayout(this);
        ft.setBackground(oval(ACCENT_SOFT));
        ImageView fv = new ImageView(this);
        Face.set(fv, R.drawable.bubble_face);
        int fs = dp(this, Face.size(this, 30, 36));
        ft.addView(fv, new FrameLayout.LayoutParams(fs, fs, Gravity.CENTER));
        fr.addView(ft, new LinearLayout.LayoutParams(dp(this, 38), dp(this, 38)));
        LinearLayout.LayoutParams fp = weight1();
        fp.setMarginStart(dp(this, 12));
        fr.addView(segmented(this, new String[][]{{"buddy", getString(R.string.setup_face_buddy)},
                {"picture", getString(R.string.setup_face_picture)}}, own ? "picture" : "buddy", false, v -> {
            Prefs.setFace(this, v);
            if ("picture".equals(v) && Face.picture(this) == null) { // none saved yet, or it can't be read
                Prefs.setFace(this, "buddy");
                pickFace();
            } else {
                faceChanged();
            }
        }), fp);
        ap.addView(fr, topGap(10));
        ap.addView(text(this, getString(R.string.setup_face_note) + " " + getString(R.string.setup_face_gif), 13, MUTED),
                topGap(8));
        if (own) {
            TextView change = text(this, getString(R.string.setup_face_change), 14, ACCENT_TEXT);
            change.setMinHeight(dp(this, 44));
            change.setGravity(Gravity.CENTER_VERTICAL);
            change.setOnClickListener(v -> pickFace());
            ap.addView(change, wrap());
        }
        if (own && Face.animated(this)) fullRows("face", ap); // how an animated picture plays on the bubble
        addCard(ap);
        LinearLayout nm = card();
        nm.addView(valueRow(getString(R.string.setup_name), Prefs.assistant(this), v -> nameSheet()), full());
        addCard(nm);
        LinearLayout th = card();
        th.addView(switchRow(this, getString(R.string.setup_thinking_open), getString(R.string.setup_thinking_open_info),
                Prefs.thinkingOpen(this), on -> Prefs.setThinkingOpen(this, on)), full());
        addCard(th);
    }

    /**
     * Agents and models: what new chats use (the default agent and its model) and what safety checks run on, then
     * everything that's connected (plans, services, models on this phone) with its state and what it costs,
     * Add a connection, the agents installed, GitHub and the download server. Each row opens the screen that already
     * sets that thing up.
     */
    private void agentSection() {
        TextView lead = text(this, getString(R.string.agents_lead), 15, TEXT2);
        lead.setPaddingRelative(dp(this, 20), 0, dp(this, 20), 0);
        list.addView(lead, full());

        // ---- new chats use
        String backend = Prefs.backend(this);
        list.addView(sectionLabel(this, getString(R.string.agents_new_chats)));
        LinearLayout nc = card();
        nc.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 14));
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(agentTile(this, backend));
        LinearLayout tt = column(this);
        tt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        tt.addView(title(this, Account.nameOf(backend), 17));
        String d = Models.agentDefault(backend);
        tt.addView(single(text(this, d.isEmpty() ? getString(R.string.agents_model_default) : Models.label(backend, d), 14, TEXT2)));
        boolean ready = SetupState.signedIn(this, backend);
        String on = ready ? runsOn(backend, d) : getString(R.string.agents_not_set_up);
        if (!on.isEmpty()) tt.addView(single(text(this, on, 13, ready ? MUTED : ERR)));
        top.addView(tt, weight1());
        top.addView(pill(getString(R.string.agents_change), v -> pickAgentSheet()));
        nc.addView(top, full());
        LinearLayout auto = switchRow(this, getString(R.string.new_chat_default_agent), getString(R.string.new_chat_default_agent_info),
                Prefs.newChatDefaultAgent(this), use -> Prefs.setNewChatDefaultAgent(this, use));
        auto.setPaddingRelative(0, dp(this, 14), 0, dp(this, 14)); // (the card has the sides' 16dp)
        nc.addView(auto, full());
        View line = divider();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1));
        nc.addView(line, lp);
        nc.addView(protect(smallJobsRow()), full()); // what checks the agents' taps: the user's own choice
        addCard(nc);

        // ---- connected
        list.addView(sectionLabel(this, getString(R.string.agents_connected)));
        LinearLayout g = card();
        for (Object[] c : connected()) {
            if (g.getChildCount() > 0) g.addView(divider(), lineParams());
            g.addView(connectionRow((View) c[0], (String) c[1], (String) c[2], (String) c[3], (Integer) c[4], (String) c[5],
                    (View.OnClickListener) c[6]), full());
        }
        if (g.getChildCount() == 0) {
            TextView none = text(this, getString(R.string.agents_none_connected), 15, MUTED);
            none.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
            g.addView(none, full());
        }
        addCard(g);
        for (Providers.P p : Providers.all()) { // the check's warning: it answered, but can't use the phone
            if (p.off || OnPhone.ID.equals(p.id) || !Connections.noTools(this, p.id)) continue;
            LinearLayout w = card();
            w.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 4));
            LinearLayout wr = row(this);
            wr.setGravity(Gravity.TOP);
            wr.addView(icon(this, R.drawable.ms_warning, ERR, 20));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, 0, 0);
            wt.addView(text(this, getString(R.string.conn_no_tools_warning, p.name), 14, TEXT2));
            TextView see = text(this, getString(R.string.agents_see_what), 14, ACCENT_TEXT);
            see.setTypeface(sans(this, 600));
            see.setMinHeight(dp(this, 44));
            see.setGravity(Gravity.CENTER_VERTICAL);
            see.setOnClickListener(v -> startActivity(new Intent(this, ConnectionActivity.class).putExtra("id", p.id)));
            wt.addView(see, wrap());
            wr.addView(wt, weight1());
            w.addView(wr, full());
            LinearLayout.LayoutParams wp = full();
            wp.setMargins(dp(this, 16), dp(this, 10), dp(this, 16), 0);
            list.addView(w, wp);
        }
        Button add = button(this, getString(R.string.agents_add), true);
        add.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(R.drawable.ms_add, ON_ACCENT), null, null, null);
        add.setOnClickListener(v -> startActivity(new Intent(this, AddConnectionActivity.class)));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 54));
        ap.setMargins(dp(this, 16), dp(this, 16), dp(this, 16), 0);
        list.addView(add, ap);

        // ---- agents installed
        list.addView(sectionLabel(this, getString(R.string.agents_installed)));
        LinearLayout ai = card();
        ai.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        Ui.Flow chips = new Ui.Flow(this, 8);
        List<Account> missing = new ArrayList<>();
        for (Account a : Account.ALL) {
            if (SetupState.installed(this, a.agent)) chips.addView(agentChip(a));
            else missing.add(a);
        }
        boolean none = chips.getChildCount() == 0;
        if (!none) ai.addView(text(this, getString(R.string.agents_installed_hint), 13, MUTED), full());
        if (!missing.isEmpty()) chips.addView(installChip(getString(none ? R.string.agents_install_first
                : R.string.agents_install_another), missing));
        ai.addView(chips, none ? full() : topGap(12));
        addCard(ai);

        // ---- more
        list.addView(sectionLabel(this, getString(R.string.agents_more)));
        LinearLayout more = card();
        boolean gh = GitHub.login != null && !GitHub.login.isEmpty();
        more.addView(valueRow("GitHub", gh ? "@" + GitHub.login : getString(R.string.agents_github_none),
                v -> startActivity(new Intent(this, GitHubActivity.class))), full());
        more.addView(divider(), lineParams());
        // what a chat on Default uses, per agent (issue #20)
        int set = 0;
        for (Account one : Account.ALL) if (!Models.agentDefault(one.agent).isEmpty()) set++;
        more.addView(valueRow(getString(R.string.api_keys_defaults), set == 0 ? getString(R.string.api_keys_own_default)
                : getResources().getQuantityString(R.plurals.agents_defaults_set, set, set), v -> defaultsSheet(this)), full());
        more.addView(divider(), lineParams());
        // where Buddy's Linux downloads from: Alpine's and npm's own servers, a mirror in the country, or the user's own
        more.addView(valueRow(getString(R.string.setup_mirror), mirrorLabel(Mirrors.current(this)), v -> mirrorSheet()), full());
        addCard(more);
    }

    /** "On your Claude plan": what the default agent's chats run on, "" when its model line says it already. */
    private String runsOn(String agent, String model) {
        if (Providers.of(model) != null) return ""; // "… via OpenRouter"
        Account a = Account.of(agent);
        switch (agent) {
            case "claude": return SetupState.ownModels(this, agent) ? getString(R.string.agents_on_claude) : "";
            case "codex": return SetupState.planSignedIn(this, agent) ? getString(R.string.agents_on_chatgpt) : "";
            case "agy": return getString(R.string.agents_on_google);
            case "grok": return getString(R.string.agents_on_grok);
            case "copilot": return getString(R.string.agents_on_copilot);
            case "vibe": return getString(SetupState.planSignedIn(this, agent) ? R.string.agents_on_mistral : R.string.agents_on_vibe);
            case "muse": return getString(SetupState.planSignedIn(this, agent) ? R.string.agents_on_muse : R.string.agents_on_muse_key);
            default: return a.plan.isEmpty() ? "" : getString(R.string.agents_on, a.planLabel()); // OpenCode, Pi, Hermes
        }
    }

    static Providers.P reviewerService(android.content.Context c, String h) {
        // Claude Code without its plan runs on a service, and Buddy maps every model it names, Haiku too, to that
        // service's model (Providers.claudeEnv): that's the one it really uses, and picking another changes nothing
        Providers.P svc = null;
        if ("claude".equals(h) && !SetupState.ownModels(c, h)) {
            svc = Providers.of(Models.agentDefault("claude"));
            if (svc == null && !Providers.forAgent("claude").isEmpty()) svc = Providers.forAgent("claude").get(0);
        }
        return svc;
    }

    /** "Small jobs use Haiku": the model the smart reviewer runs on, for chats of the default agent (Reviewer.harness). */
    private View smallJobsRow() {
        String h = Reviewer.harness(this, Prefs.backend(this));
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(0, dp(this, 12), 0, 0);
        LinearLayout t = column(this);
        t.setPaddingRelative(0, 0, dp(this, 8), 0);
        r.addView(t, weight1());
        if (h == null) { // neither Claude Code nor Codex: nothing to run the checks on
            t.addView(title(this, getString(R.string.agents_small_none), 15));
            t.addView(text(this, getString(R.string.agents_small_none_info), 13, MUTED));
            return r;
        }
        String m = Prefs.reviewerModel(this, h);
        Providers.P svc = reviewerService(this, h);
        String shown = svc != null ? Models.label(h, Providers.ref(svc, svc.defaultModel()))
                : !m.isEmpty() ? Models.label(h, m) : "claude".equals(h) ? "Haiku" : getString(R.string.agents_small_codex);
        t.addView(title(this, getString(R.string.agents_small, shown), 15));
        t.addView(text(this, getString(m.isEmpty() && svc == null ? R.string.agents_small_info_cheap : R.string.agents_small_info,
                Account.nameOf(h)) + " " + getString(R.string.agents_small_names), 13, MUTED));
        if (svc == null) {
            r.addView(pill(getString(R.string.agents_change), v -> reviewerModelSheet(this, h, m, picked -> {
                Prefs.setReviewerModel(this, h, picked);
                render();
            })));
        }
        return r;
    }

    /** The default agent: the ones ready to answer, then the others, which lead to their setup. Then its model. */
    private void pickAgentSheet() {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.agents_pick_title), null);
        final Dialog[] d = new Dialog[1];
        java.util.Set<String> off = notReady();
        for (int pass = 0; pass < 2; pass++) {
            LinearLayout g = null;
            for (Account a : Account.ALL) {
                boolean ready = !off.contains(a.agent);
                if (ready != (pass == 0)) continue;
                if (g == null) g = sheetGroup(this, c, pass == 0 ? null : getString(R.string.agents_not_set_up), 68);
                LinearLayout end = row(this);
                if (a.agent.equals(Prefs.backend(this))) end.addView(icon(this, R.drawable.ms_check, ACCENT, 22));
                if (!ready) end.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
                g.addView(agentRow(a, ready ? a.tagline() : getString(R.string.agents_pick_set_up), end, v -> {
                    d[0].dismiss();
                    if (!ready) {
                        openAgent(a.agent);
                        return;
                    }
                    Prefs.setBackend(this, a.agent);
                    render();
                    pickDefault(this, a.agent, this::render); // then its model (closed: it keeps the one it has)
                }), full());
            }
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /**
     * Everything that's set up and usable, as rows {tile, name, runs in, status, status color, cost, on tap}: the
     * agents' own sign-ins, the services, the models on this phone. A cost Buddy can't know (a provider
     * connected inside OpenCode or Pi) is left blank rather than guessed.
     */
    private List<Object[]> connected() {
        List<Object[]> out = new ArrayList<>();
        String signedIn = getString(R.string.conn_status_signed_in), freeOrPlan = getString(R.string.agents_cost_free_or_plan);
        if (SetupState.ownModels(this, "claude")) out.add(plan("claude", getString(R.string.agents_claude_plan), signedIn,
                getString(R.string.agents_cost_subscription)));
        if (SetupState.planSignedIn(this, "codex")) out.add(plan("codex", getString(R.string.agents_chatgpt_plan), signedIn,
                getString(R.string.agents_cost_subscription)));
        if (SetupState.signedIn(this, "opencode")) {
            out.add(plan("opencode", getString(R.string.conn_opencode_free), getString(R.string.conn_status_ready),
                    getString(R.string.agents_cost_free)));
            // an OpenCode account (Zen's models are billed to it) and a Go key, as OpenCode's last list said
            if (Prefs.opencodeAccount(this)) out.add(plan("opencode", getString(R.string.agents_opencode_account), signedIn,
                    getString(R.string.agents_cost_pay)));
            if (Prefs.opencodeGo(this)) out.add(plan("opencode", getString(R.string.conn_opencode_go),
                    getString(R.string.conn_status_key), getString(R.string.agents_cost_subscription)));
            String p = Account.OPENCODE.plan; // providers connected in OpenCode itself: a plan or a key, Buddy can't tell
            if (!p.isEmpty() && !"free models".equals(p)) out.add(plan("opencode", p, signedIn, ""));
        }
        // (these three have free use within limits and paid plans; which one the account has, they don't say)
        if (SetupState.signedIn(this, "agy")) out.add(plan("agy", getString(R.string.agents_google), signedIn, freeOrPlan));
        if (SetupState.signedIn(this, "grok")) out.add(plan("grok", getString(R.string.agents_grok), signedIn, freeOrPlan));
        if (SetupState.signedIn(this, "copilot")) out.add(plan("copilot", getString(R.string.agents_copilot), signedIn, freeOrPlan));
        // (Mistral's API has a free plan and paid ones; which one the key is on, Vibe doesn't say)
        // (its account's sign-in gets a key too: Buddy marks which way it came, see Account.VIBE_MARK)
        boolean mistralAccount = SetupState.planSignedIn(this, "vibe");
        if (SetupState.signedIn(this, "vibe")) out.add(plan("vibe", getString(mistralAccount ? R.string.conn_mistral_account
                : R.string.agents_mistral_key), mistralAccount ? signedIn : getString(R.string.conn_status_key), freeOrPlan));
        // (a Meta account's sign-in, or a key; what either costs, Muse doesn't say)
        boolean metaAccount = SetupState.planSignedIn(this, "muse");
        if (SetupState.signedIn(this, "muse")) out.add(plan("muse", getString(metaAccount ? R.string.agents_meta
                : R.string.agents_meta_key), metaAccount ? signedIn : getString(R.string.conn_status_key), ""));
        if (SetupState.ownModels(this, "pi")) { // (not when Pi is there for Buddy's services alone: their rows say so)
            // one row per provider Pi is signed in to: a plan when it's an account's sign-in, else a key
            String types = Account.PI.piTypes;
            if (types.isEmpty()) out.add(plan("pi", Account.PI.planLabel(), signedIn, ""));
            else for (String t : types.split(",")) {
                String id = t.trim().replaceFirst(":.*", "");
                if (id.isEmpty()) continue;
                boolean account = Account.PI.piPlan(id);
                String name = !account ? Account.piName(id) : "anthropic".equals(id) ? getString(R.string.agents_claude_plan)
                        : "openai-codex".equals(id) ? getString(R.string.agents_chatgpt_plan)
                        : "github-copilot".equals(id) ? getString(R.string.agents_copilot) : Account.piName(id);
                out.add(plan("pi", name, account ? signedIn : getString(R.string.conn_status_key), !account
                        ? getString(R.string.agents_cost_pay) : "github-copilot".equals(id) ? freeOrPlan
                        : getString(R.string.agents_cost_subscription)));
            }
        }
        if (SetupState.ownModels(this, "hermes")) out.add(plan("hermes", Account.HERMES.planLabel(), signedIn, ""));
        for (Providers.P p : Providers.all()) {
            if (OnPhone.ID.equals(p.id)) continue; // (below, by model)
            // every service the same way, a key online or a server of your own: who runs it, its state (or what's
            // left, where it says), what it costs
            Connections.refreshBalance(this, p, false);
            String runs = Connections.runs(this, p);
            String[] st = ConnectionActivity.status(this, p);
            String bal = Connections.balance(p.id);
            if ("ok".equals(st[1]) && bal != null && !bal.isEmpty()) st = new String[]{bal, "text"};
            int color = "ok".equals(st[1]) ? OK : "err".equals(st[1]) ? ERR : "text".equals(st[1]) ? TEXT : MUTED;
            out.add(new Object[]{letterTile(p.name), p.name, runs, st[0], color, Connections.cost(this, p),
                    (View.OnClickListener) v -> startActivity(new Intent(this, ConnectionActivity.class).putExtra("id", p.id))});
        }
        // the models on this phone, in one row (they share a screen and an engine): by name when there's one,
        // else their names on the second line
        // (in Buddy Code the engine is Buddy's own, part of the app)
        boolean engine = Edition.DOWNLOADED_NATIVE ? OnPhone.engineReady(this) : OnPhone.buddyEngine(this, OnPhone.model(BuddyEngine.ID));
        List<String> onPhone = new ArrayList<>();
        for (OnPhone.Model m : OnPhone.downloaded(this)) {
            onPhone.add(m.name);
            engine |= OnPhone.backendReady(this, m); // (one on Buddy's own engine needs no llama.cpp)
        }
        if (!onPhone.isEmpty()) {
            String lite = getString(R.string.agents_runs_in_lite, Account.nameOf("opencode"));
            out.add(new Object[]{iconTile(this, R.drawable.ms_memory), onPhone.size() == 1 ? getString(R.string.agents_on_phone, onPhone.get(0))
                    : getString(R.string.onphone_title),
                    onPhone.size() == 1 ? lite : android.text.TextUtils.join(", ", onPhone) + "\n" + lite,
                    getString(engine ? R.string.conn_status_ready : R.string.agents_engine_missing), engine ? OK : MUTED,
                    getString(R.string.agents_cost_offline),
                    (View.OnClickListener) v -> startActivity(new Intent(this, OnPhoneActivity.class))});
        }
        return out;
    }

    private Object[] plan(String agent, String name, String status, String cost) {
        return new Object[]{agentTile(this, agent), name, getString(R.string.agents_runs_in, Account.nameOf(agent)), status, OK,
                cost, (View.OnClickListener) v -> openAgent(agent)};
    }

    private View connectionRow(View tile, String name, String runs, String status, int color, String cost, View.OnClickListener l) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        r.setBackgroundResource(ripple(this, false));
        r.addView(tile);
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        t.addView(single(title(this, name, 16)));
        t.addView(runs.contains("\n") ? text(this, runs, 13, MUTED) : single(text(this, runs, 13, MUTED))); // (names, then the agent)
        r.addView(t, weight1());
        LinearLayout s = column(this);
        s.setGravity(Gravity.END);
        TextView st = text(this, status, 13, color);
        st.setTypeface(sans(this, 600));
        s.addView(st, wrap());
        if (!cost.isEmpty()) s.addView(text(this, cost, 12, MUTED), wrap());
        r.addView(s, wrap());
        r.setOnClickListener(l);
        return r;
    }

    /** A service's tile: its first letter. */
    private View letterTile(String name) {
        TextView t = text(this, name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(locale(this)), 16, TEXT);
        t.setTypeface(sans(this, 700));
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(this, CARD2, 11));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        return t;
    }

    /** An installed agent with its version; tap to update it, sign in or remove it. */
    private View agentChip(Account a) {
        TextView t = chip(a.name(), CARD2);
        if (!a.version.isEmpty()) {
            android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(a.name() + " ");
            int from = b.length();
            b.append(a.version);
            b.setSpan(new android.text.style.ForegroundColorSpan(MUTED), from, b.length(), 0);
            b.setSpan(new android.text.style.TypefaceSpan(mono(this, 400)), from, b.length(), 0);
            t.setText(b);
        }
        t.setOnClickListener(v -> openAgent(a.agent));
        return t;
    }

    /** "Install another": a sheet with the agents that aren't here. */
    private View installChip(String label, List<Account> missing) {
        TextView t = chip(label, 0x00000000);
        t.setBackground(outlined(this, 0x00000000, 12, OUTLINE, 1));
        t.setCompoundDrawablesRelative(tinted(R.drawable.ms_add, ACCENT_TEXT), null, null, null);
        t.setCompoundDrawablePadding(dp(this, 6));
        t.setOnClickListener(v -> {
            LinearLayout c = column(this);
            sheetTitle(c, getString(R.string.agents_install_first), null);
            LinearLayout g = sheetGroup(this, c, null, 68);
            final Dialog[] d = new Dialog[1];
            for (Account a : missing) g.addView(agentRow(a, a.tagline(), icon(this, R.drawable.ms_chevron_right, MUTED, 22), x -> {
                d[0].dismiss();
                openAgent(a.agent);
            }), full());
            d[0] = bottomSheet(this, c);
            d[0].show();
        });
        return t;
    }

    private TextView chip(String label, int bg) {
        TextView t = text(this, label, 13, TEXT);
        t.setTypeface(sans(this, 500));
        t.setMinHeight(dp(this, 44));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPaddingRelative(dp(this, 12), dp(this, 7), dp(this, 12), dp(this, 7));
        t.setBackground(rounded(this, bg, 12));
        return t;
    }

    /** An agent in a sheet's group: its tile, its name (and that it has a free tier), a line about it, what's at the end. */
    private View agentRow(Account a, String sub, View end, View.OnClickListener l) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        r.addView(agentTile(this, a.agent));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        LinearLayout nm = row(this);
        nm.addView(title(this, a.name(), 15));
        if (a.freeTier()) {
            LinearLayout.LayoutParams fp = wrap();
            fp.setMarginStart(dp(this, 8));
            nm.addView(freeTag(this), fp);
        }
        t.addView(nm);
        t.addView(text(this, sub, 13, MUTED));
        r.addView(t, weight1());
        if (end != null) r.addView(end);
        r.setOnClickListener(l);
        return r;
    }

    /** "Change": a small rounded button. */
    private View pill(String label, View.OnClickListener l) {
        Button b = button(this, label, false);
        b.setBackground(rounded(this, CARD2, 22));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout valueRow(String title, String value, View.OnClickListener l) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 8));
        r.setMinimumHeight(dp(this, 56));
        r.setBackgroundResource(ripple(this, false));
        r.addView(text(this, title, 16, TEXT), weight1());
        TextView v = single(text(this, value, 14, MUTED));
        v.setMaxWidth(dp(this, 200));
        r.addView(v, wrap());
        r.setOnClickListener(l);
        return r;
    }

    private android.graphics.drawable.Drawable tinted(int res, int color) {
        android.graphics.drawable.Drawable dr = getDrawable(res).mutate();
        dr.setTint(color);
        dr.setBounds(0, 0, dp(this, 18), dp(this, 18));
        return dr;
    }

    /**
     * The shell commands that set a variable for every shell: its line in ~/.bashrc ends with Buddy's mark, and one from
     * before goes first, so there is only ever one. A line without the mark is the user's and stays; the new one comes
     * last, on a line of its own, and counts. (sed -i would put a file in the place of a .bashrc that is a link.)
     */
    static String keepInBashrc(String name, String value) {
        String mark = " # Buddy phone tools";
        return "touch ~/.bashrc && f=$(readlink -f ~/.bashrc) && sed -i '/^export " + name + "=.*" + mark + "$/d' \"$f\""
                + " && { [ -z \"$(tail -c 1 \"$f\")\" ] || echo >> \"$f\"; }"
                + " && echo '" + ("export " + name + "=" + value + mark).replace("'", "'\\''") + "' >> \"$f\"";
    }

    /** The commands on Tools and connections that are unfolded: "phone", "tailnet", "ssh". */
    private final java.util.Set<String> commandsShown = new java.util.HashSet<>();
    /** Whose command "Phone tools on Tailscale" shows: unix, windows, or other (MCP apps). */
    private String tailnetFor = "unix";

    /**
     * A command for a terminal: the button that copies it, and the command itself folded away under it, since most people
     * only paste it. shown: as the page shows it, without its key; copied: made when it is copied; then: null for nothing.
     */
    private void command(LinearLayout into, String id, String shown, String label, java.util.function.Supplier<String> copied, Runnable then) {
        Button copy = button(this, getString(R.string.setup_copy_command), false);
        copy.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ms_content_copy, 0, 0, 0);
        copy.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(TEXT));
        copy.setCompoundDrawablePadding(dp(this, 8));
        copy.setOnClickListener(v -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label, copied.get()));
            Toast.makeText(this, R.string.setup_command_copied, Toast.LENGTH_SHORT).show();
            if (then != null) then.run();
        });
        LinearLayout.LayoutParams cp = wrap();
        cp.topMargin = dp(this, 12);
        into.addView(copy, cp);
        boolean open = commandsShown.contains(id);
        LinearLayout fold = row(this);
        fold.setMinimumHeight(dp(this, 44));
        fold.setBackgroundResource(ripple(this, false));
        TextView name = title(this, getString(R.string.setup_show_command), 14);
        name.setTextColor(ACCENT_TEXT);
        fold.addView(name, weight1());
        fold.addView(icon(this, open ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, ACCENT_TEXT, 20));
        fold.setOnClickListener(v -> {
            if (!commandsShown.remove(id)) commandsShown.add(id);
            render();
        });
        into.addView(folds(fold, open), topGap(4));
        if (open) into.addView(codeBlock(this, shown), topGap(4));
    }

    /** The choices of a segmented control 44dp high. */
    private LinearLayout roomy(LinearLayout segmented) {
        for (int i = 0; i < segmented.getChildCount(); i++) segmented.getChildAt(i).setMinimumHeight(dp(this, 44));
        return segmented;
    }

    /** The command that gives an agent in another terminal Buddy's phone tools. */
    private void phoneToolsSection() {
        list.addView(sectionLabel(this, getString(R.string.setup_phone_tools)));
        LinearLayout mcp = card();
        mcp.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 16));
        mcp.addView(text(this, getString(R.string.setup_phone_tools_info), 14, MUTED));
        // (in two rows: seven names side by side were cut)
        String[][][] rows = {{{"claude", "claude"}, {"codex", "codex"}, {"opencode", "opencode"}, {"agy", "agy"}},
                {{"grok", "grok"}, {"copilot", "copilot"}, {"pi", "pi"}}};
        for (int i = 0; i < rows.length; i++) {
            mcp.addView(roomy(segmented(this, rows[i], mcpAgent, true, v -> {
                mcpAgent = v;
                render();
            })), topGap(i == 0 ? 12 : 6));
        }
        String token = Prefs.token(this);
        String url = "http://127.0.0.1:" + McpServer.PORT + "/mcp";
        // each agent gets a 10-minute tool timeout: an approval card may wait for the user (the default is a minute)
        final String cmd = "codex".equals(mcpAgent)
                // Codex reads the bearer token from an environment variable, so save it in ~/.bashrc too; `codex mcp
                // add` has no timeout option, so that line goes under the table it just wrote
                ? "codex mcp add phone --url " + url + " --bearer-token-env-var BUDDY_TOKEN"
                + " && sed -i '/^\\[mcp_servers\\.phone\\]$/a tool_timeout_sec = 600' ~/.codex/config.toml"
                + " && " + keepInBashrc("BUDDY_TOKEN", token) + " && export BUDDY_TOKEN=" + token
                : "opencode".equals(mcpAgent)
                // OpenCode reads extra config from OPENCODE_CONFIG_CONTENT; keep it for every shell
                ? keepInBashrc("OPENCODE_CONFIG_CONTENT", "'{\"mcp\":{\"phone\":{\"type\":\"remote\",\"url\":\"" + url
                + "\",\"oauth\":false,\"timeout\":600000,\"headers\":{\"Authorization\":\"Bearer " + token
                + "\"}}}}'") + " && . ~/.bashrc"
                : "agy".equals(mcpAgent)
                // Antigravity keeps it in ~/.gemini/config/mcp_config.json
                ? "agy mcp add --header 'Authorization: Bearer " + token + "' phone " + url
                : "grok".equals(mcpAgent)
                // Grok keeps it in ~/.grok/config.toml; as for Codex, the timeout line goes under the table it just wrote
                // (running it again rewrites the table, so the line is never doubled)
                ? "grok mcp add --transport http phone " + url + " --header 'Authorization: Bearer " + token + "'"
                + " && sed -i '/^\\[mcp_servers\\.phone\\]$/a tool_timeout_sec = 600' ~/.grok/config.toml"
                : "copilot".equals(mcpAgent)
                // Copilot keeps it in ~/.copilot/mcp-config.json. `copilot mcp add` can't write that file in Buddy's Linux
                // (proot turns its lock's hard link into a symlink, which it refuses), so Node, which Copilot runs on,
                // adds the phone itself and keeps the other servers (run again to update)
                ? "node -e 'const fs=require(\"fs\"),f=require(\"os\").homedir()+\"/.copilot/mcp-config.json\";let c={};"
                + "try{c=JSON.parse(fs.readFileSync(f,\"utf8\").replace(/^\\s*\\/\\/.*$/gm,\"\"))}catch(e){}"
                + "c.mcpServers=c.mcpServers||{};c.mcpServers.phone={type:\"http\",url:\"" + url + "\",headers:{Authorization:\"Bearer "
                + token + "\"},tools:[\"*\"],timeout:600000};fs.mkdirSync(require(\"path\").dirname(f),{recursive:true});"
                + "fs.writeFileSync(f,JSON.stringify(c,null,2)+\"\\n\")'"
                : "pi".equals(mcpAgent)
                // Pi keeps it in ~/.pi/agent/mcp.json, its timeout in seconds; "direct" declares the tools to the model
                // (otherwise they are reached through its code tool)
                ? "pi mcp add phone --url " + url + " --header 'Authorization=Bearer " + token + "' --exposure direct"
                + " && f=~/.pi/agent/mcp.json && jq '.mcpServers.phone.timeout = 600' $f > $f.new && mv $f.new $f"
                // add-json refuses a name that's already there, so the earlier setup goes first (run again to update)
                : "claude mcp remove -s user phone >/dev/null 2>&1; claude mcp add-json -s user phone '{\"type\":\"http\",\"url\":\"" + url
                + "\",\"headers\":{\"Authorization\":\"Bearer " + token + "\"},\"timeout\":600000}'";
        // the token is masked on screen so screenshots never leak it
        command(mcp, "phone", cmd.replace(token, token.substring(0, 4) + "••••••••"), "Buddy MCP", () -> cmd, () -> {
            if (!Edition.ON_DEMAND_SERVICE) return;
            OutsideSessions.setTerminalTools(true); // (the agent it is for works while Buddy isn't open: the switch below)
            render();
        });
        mcp.addView(textAction(this, getString(R.string.setup_new_key), v -> confirmSheet(this, getString(R.string.setup_new_key_ask),
                getString(R.string.setup_new_key_info), getString(R.string.setup_new_key), true, true, () -> {
                    ServerKey.renew(this);
                    render();
                })), topGap(4));
        if (Edition.ON_DEMAND_SERVICE) mcp.addView(OnDemandUi.terminalSwitch(this), topGap(4));
        fullRows("outside", mcp);
        addCard(mcp);
        tailnetCard();

    }

    /**
     * Phone tools on Tailscale (see Tailnet): a switch, the phone's Tailscale address, and the computers paired for
     * it, each with the command that gives Claude Code there the phone tools, and Remove.
     */
    private void tailnetCard() {
        LinearLayout tn = card();
        tn.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 16));
        boolean on = Prefs.tailnetTools(this);
        LinearLayout tw = infoSwitchRow(this, getString(R.string.setup_tailnet), getString(R.string.setup_tailnet_short),
                getString(R.string.setup_tailnet_info), on, v -> {
                    Prefs.setTailnetTools(this, v);
                    if (Edition.ON_DEMAND_SERVICE) Tailnet.hold(this);
                    render();
                });
        tw.setPaddingRelative(0, dp(this, 10), 0, dp(this, 10)); // (the card has the room at the sides)
        tn.addView(protect(tw), full());
        if (on) {
            java.net.InetAddress at = Tailnet.address(this);
            tn.addView(text(this, at == null ? getString(R.string.setup_tailnet_no_address)
                    : getString(R.string.setup_tailnet_address, at.getHostAddress()), 13, at == null ? ERR : MUTED), topGap(8));
            // pairing starts on the computer: this command asks the phone, the user approves it on a card here, and the
            // key goes straight into Claude Code's settings there (it never shows, nor goes through the clipboard)
            if (at != null) {
                tn.addView(text(this, getString(R.string.setup_tailnet_pair_info), 14, MUTED), topGap(10));
                // paired again (a new key replaces the computer's old one, see Tailnet.add), the old entry goes first
                String url = "http://" + at.getHostAddress() + ":" + McpServer.PORT + "/pair?name=";
                String unix = "c=\"$(curl -sf -X POST \"" + url + "$(hostname)\")\" && { claude mcp remove -s user phone "
                        + ">/dev/null 2>&1; claude mcp add-json -s user phone \"$c\"; } || echo \"Not paired\"";
                // Windows PowerShell has no && or $( ), its curl is another tool, and it drops the quotes inside JSON
                // handed to a program: the answer is read as an object, and Claude Code gets the key as a header
                String windows = "$r = $null; $r = Invoke-RestMethod -Method Post \"" + url + "$env:COMPUTERNAME\"; "
                        + "if ($r) { claude mcp remove -s user phone 2>$null; claude mcp add -s user --transport http phone "
                        + "$r.url --header (\"Authorization: \" + $r.headers.Authorization) }";
                // any other MCP app: the npm bridge, which pairs the same way on its first tool call (mcp-bridge/README.md)
                String other = "npx -y buddy-phone-bridge\nBUDDY_URL=http://" + at.getHostAddress() + ":" + McpServer.PORT;
                tn.addView(roomy(segmented(this, new String[][]{{"unix", "Mac · Linux"}, {"windows", "Windows"},
                        {"other", getString(R.string.setup_tailnet_others)}}, tailnetFor, false, v -> {
                    tailnetFor = v;
                    render();
                })), topGap(12));
                final String cmd = "windows".equals(tailnetFor) ? windows : "other".equals(tailnetFor) ? other : unix;
                tn.addView(text(this, "windows".equals(tailnetFor) ? "Claude Code · Windows PowerShell" : "other".equals(tailnetFor)
                        ? getString(R.string.setup_tailnet_others_info) : "Claude Code · Mac · Linux · WSL", 13, MUTED), topGap(8));
                command(tn, "tailnet", cmd, "Buddy pairing", () -> cmd, null);
            }
            for (Tailnet.Device d : Tailnet.devices(this)) {
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.addView(text(this, d.name, 15, TEXT), weight1());
                Button rm = dangerButton(this, getString(R.string.web_remove));
                rm.setOnClickListener(v -> confirmSheet(this, getString(R.string.web_remove_title, d.name),
                        getString(R.string.setup_tailnet_remove_text), getString(R.string.web_remove), true, true, () -> {
                            Tailnet.remove(this, d.id);
                            render();
                        }));
                r.addView(rm, wrap());
                tn.addView(r, topGap(10));
            }
        }
        addCard(tn);
    }

    /** Voices that need an agent signed in: Claude's dictation Claude Code, ChatGPT's voice Codex. Otherwise greyed out. */
    private java.util.Set<String> noVoice() {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (!SetupState.planSignedIn(this, "claude")) out.add("claude");
        if (!SetupState.planSignedIn(this, "codex")) out.add("chatgpt");
        return out;
    }

    /** Voice, when the user speaks: what hears them, when it stops, their languages. */
    private void listeningSection() {
        LinearLayout g = section(getString(R.string.voice_you_speak), 16);
        String engine = Prefs.voiceEngine(this);
        List<String[]> engines = new ArrayList<>();
        engines.add(new String[]{"phone", getString(R.string.setup_voice_phone), getString(R.string.setup_voice_input_phone)});
        if (Edition.DOWNLOADED_NATIVE) engines.add(new String[]{"parakeet", "Parakeet", getString(R.string.setup_voice_input_parakeet)});
        engines.add(new String[]{"claude", "Claude", getString(R.string.setup_voice_input_claude)});
        engines.add(new String[]{"chatgpt", "ChatGPT", getString(R.string.setup_voice_input_chatgpt)});
        pickRow(g, R.string.setup_voice_input, getString("claude".equals(engine) ? R.string.agents_on_claude
                : "chatgpt".equals(engine) ? R.string.agents_on_chatgpt
                : "parakeet".equals(engine) ? R.string.voice_input_parakeet_short : R.string.voice_input_phone_short),
                null, engines.toArray(new String[0][]), engine, v -> {
                    if ("parakeet".equals(engine) && !"parakeet".equals(v)) Parakeet.stopLater(); // its memory, at once
                    Prefs.setVoiceEngine(this, v);
                });
        if (Edition.DOWNLOADED_NATIVE && "parakeet".equals(engine)) parakeetRow(padded(g));
        // when listening ends: the engine waits for quiet, which noise around never gives (#60)
        pickRow(g, R.string.setup_voice_pause, null, getString(R.string.setup_voice_pause_info),
                new String[][]{{"0", getString(R.string.setup_voice_auto)},
                        {"1000", getString(R.string.rules_seconds, 1)}, {"2000", getString(R.string.rules_seconds, 2)},
                        {"3000", getString(R.string.rules_seconds, 3)}, {"-1", getString(R.string.setup_voice_pause_off)}},
                String.valueOf(Prefs.voicePauseMs(this)), v -> Prefs.setVoicePauseMs(this, Long.parseLong(v)));
        pickRow(g, R.string.setup_voice_max, null, null, new String[][]{{"0", getString(R.string.setup_voice_no_limit)},
                        {"60000", getString(R.string.rules_minutes, 1)}, {"120000", getString(R.string.rules_minutes, 2)},
                        {"300000", getString(R.string.rules_minutes, 5)}},
                String.valueOf(Prefs.voiceMaxMs(this)), v -> Prefs.setVoiceMaxMs(this, Long.parseLong(v)));
        languageRows(g);
        // on its own, whether replies are read aloud or not (#56)
        g.addView(infoSwitchRow(this, getString(R.string.setup_pause_listening), getString(R.string.voice_pause_short),
                getString(R.string.setup_pause_listening_info), Prefs.pauseMediaForListening(this), on -> {
                    Prefs.setPauseMediaForListening(this, on);
                    if (on) mediaAccess();
                }));
    }

    /** A row with the value of a choice; a tap opens its sheet (see PickSheet). about: what the sheet says over it. */
    void pickRow(LinearLayout g, int title, String line, String about, String[][] options, String now, Pick l) {
        String shown = "";
        for (String[] o : options) if (o[0].equals(now)) shown = o[1];
        g.addView(linkRow(this, getString(title), line, shown, v -> PickSheet.show(this, getString(title), about, options, now,
                noVoice(), false, picked -> {
                    l.onPick(picked);
                    render();
                }, this::needSignIn)));
    }

    /** The languages the user speaks, as chips, and which of them Buddy listens for at first. */
    private void languageRows(LinearLayout g) {
        List<String> chosen = java.util.Arrays.asList(Prefs.voiceLangs(this).split(","));
        LinearLayout box = padded(g);
        box.addView(title(this, getString(R.string.setup_languages), 15));
        Ui.Flow chips = new Ui.Flow(this, 8);
        for (String lang : chosen) {
            View chip = chip(Voice.languageName(lang), true);
            chip.setOnClickListener(v -> languagesSheet());
            chip.setOnLongClickListener(v -> { // (the quick way to the row under it)
                Prefs.setVoiceLang(this, lang);
                render();
                return true;
            });
            chips.addView(chip);
        }
        View add = chip(getString(R.string.perms_add), false);
        add.setOnClickListener(v -> languagesSheet());
        chips.addView(add);
        box.addView(chips, topGap(10));
        String now = Prefs.voiceLang(this);
        List<String[]> options = new ArrayList<>();
        for (String lang : chosen) options.add(new String[]{lang, Voice.languageName(lang)});
        if (chosen.size() == 1) g.addView(linkRow(this, getString(R.string.setup_languages_default), null, Voice.languageName(now), null));
        else pickRow(g, R.string.setup_languages_default, null, getString(R.string.setup_languages_tip),
                options.toArray(new String[0][]), now, v -> Prefs.setVoiceLang(this, v));
    }

    private TextView chip(String name, boolean on) {
        TextView t = text(this, name, 14, on ? ACCENT_TEXT : TEXT);
        t.setTypeface(sans(this, on ? 600 : 500));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(this, 44));
        t.setMinWidth(dp(this, 56));
        t.setPaddingRelative(dp(this, 14), dp(this, 8), dp(this, 14), dp(this, 8));
        t.setBackground(rounded(this, on ? ACCENT_SOFT : CARD2, 22));
        return t;
    }

    /** Every language Buddy can listen for, each with a switch; one stays on. */
    private void languagesSheet() {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.setup_languages), getString(R.string.setup_languages_pick));
        LinearLayout g = sheetGroup(this, c, null, 16);
        for (String[] lang : Voice.languages(this)) {
            final SwitchRow[] r = new SwitchRow[1];
            r[0] = (SwitchRow) switchRow(this, lang[1], null, java.util.Arrays.asList(Prefs.voiceLangs(this).split(",")).contains(lang[0]), on -> {
                List<String> cur = new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(this).split(",")));
                if (on) cur.add(lang[0]);
                else if (cur.size() > 1) cur.remove(lang[0]);
                else r[0].set(true); // keep at least one
                Prefs.setVoiceLangs(this, android.text.TextUtils.join(",", cur));
                render();
            });
            g.addView(r[0]);
        }
        bottomSheet(this, c).show();
    }

    /** What long-pressing power does once Buddy is the phone's assistant app (AssistActivity). */
    private void assistSection() {
        LinearLayout g = section(getString(R.string.voice_power), 16);
        fullRows("assist", g); // (only the full Buddy's bubble can start a call, or listens over the lock screen)
        if (g.getChildCount() == 0) g.addView(linkRow(this, getString(R.string.setup_assist), null, null,
                v -> infoSheet(this, getString(R.string.setup_assist), getString(R.string.setup_assist_info))));
    }

    /** Remote Control, the Codex session for the ChatGPT app, SSH; chats left from the Termux days. */
    private void remoteSection() {
        list.addView(sectionLabel(this, getString(R.string.setup_remote_control)));
        LinearLayout rcc = card();
        boolean claudeIn = SetupState.planSignedIn(this, "claude");
        rcc.addView(switchRow(this, getString(R.string.setup_remote_session), getString(R.string.setup_remote_session_info),
                Prefs.remoteSession(this), on -> {
            if (on && !claudeIn) {
                Toast.makeText(this, R.string.setup_remote_sign_in_first, Toast.LENGTH_LONG).show();
                render();
                return;
            }
            Prefs.setRemoteSession(this, on);
            if (on) RemoteSession.ensure(this);
            else RemoteSession.stop();
            render();
        }), full());
        if (Prefs.remoteSession(this)) {
            LinearLayout st = row(this);
            st.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 14));
            RemoteSession.State rs = RemoteSession.state;
            st.addView(dot(this, rs == RemoteSession.State.ACTIVE ? OK : rs == RemoteSession.State.ERROR ? ERR : ACCENT, 8));
            TextView stt = monoText(this, rs == RemoteSession.State.ACTIVE
                    ? getString(R.string.setup_remote_active, Prefs.remoteName(this))
                    : rs == RemoteSession.State.ERROR ? RemoteSession.detail
                    : getString(rs == RemoteSession.State.STARTING ? R.string.setup_remote_starting
                    : R.string.setup_remote_stopped), 12,
                    rs == RemoteSession.State.ERROR ? ERR : MUTED);
            stt.setPaddingRelative(dp(this, 8), 0, 0, 0);
            st.addView(stt, weight1());
            rcc.addView(st, full());
            if (rs == RemoteSession.State.ACTIVE && RemoteSession.url != null) {
                Button open = button(this, getString(R.string.setup_remote_open), false);
                open.setOnClickListener(v -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RemoteSession.url)));
                    } catch (Exception e) {
                        Toast.makeText(this, R.string.setup_remote_open_failed, Toast.LENGTH_SHORT).show();
                    }
                });
                LinearLayout.LayoutParams op = wrap();
                op.setMargins(dp(this, 16), 0, dp(this, 16), dp(this, 14));
                rcc.addView(open, op);
            }
        }
        // a Codex session for the ChatGPT app (CodexRemote)
        rcc.addView(divider(), lineParams());
        boolean codexIn = SetupState.planSignedIn(this, "codex");
        rcc.addView(infoSwitchRow(this, getString(R.string.setup_codex_session), getString(R.string.setup_codex_session_short),
                getString(R.string.setup_codex_session_info),
                Prefs.codexRemote(this), on -> {
            if (on && !codexIn) {
                Toast.makeText(this, getString(R.string.setup_set_up_first, "Codex"), Toast.LENGTH_LONG).show();
                render();
                return;
            }
            Prefs.setCodexRemote(this, on);
            if (on) CodexRemote.ensure(this);
            else CodexRemote.stop();
            render();
        }), full());
        if (Prefs.codexRemote(this)) {
            LinearLayout cs = row(this);
            cs.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 14));
            CodexRemote.State cr = CodexRemote.state;
            cs.addView(dot(this, cr == CodexRemote.State.ACTIVE ? OK : cr == CodexRemote.State.ERROR ? ERR : ACCENT, 8));
            TextView cst = monoText(this, cr == CodexRemote.State.ACTIVE ? getString(R.string.setup_codex_active)
                    : cr == CodexRemote.State.READY ? getString(R.string.setup_codex_ready)
                    : cr == CodexRemote.State.ERROR ? CodexRemote.detail
                    : getString(cr == CodexRemote.State.STARTING ? R.string.setup_remote_starting : R.string.setup_remote_stopped),
                    12, cr == CodexRemote.State.ERROR ? ERR : MUTED);
            cst.setPaddingRelative(dp(this, 8), 0, 0, 0);
            cs.addView(cst, weight1());
            rcc.addView(cs, full());
            if (cr == CodexRemote.State.READY || cr == CodexRemote.State.ACTIVE) {
                Button pairBtn = button(this, getString(R.string.setup_codex_pair), false);
                pairBtn.setOnClickListener(v -> codexPairSheet());
                LinearLayout.LayoutParams pbp = wrap();
                pbp.setMargins(dp(this, 16), 0, dp(this, 16), dp(this, 14));
                rcc.addView(pairBtn, pbp);
            }
        }
        // SSH into Buddy's Linux from Termux (SshServer)
        rcc.addView(divider(), lineParams());
        rcc.addView(switchRow(this, getString(R.string.setup_ssh), getString(R.string.setup_ssh_info),
                Prefs.sshServer(this), on -> {
            Prefs.setSshServer(this, on);
            if (on) SshServer.ensure(this);
            else SshServer.stop();
            render();
        }), full());
        if (Prefs.sshServer(this)) {
            LinearLayout st = row(this);
            st.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 14));
            SshServer.State ss = SshServer.state;
            st.addView(dot(this, ss == SshServer.State.ACTIVE ? OK : ss == SshServer.State.ERROR ? ERR : ACCENT, 8));
            TextView stt = monoText(this, ss == SshServer.State.ACTIVE ? getString(R.string.setup_ssh_active, SshServer.PORT)
                    : ss == SshServer.State.ERROR ? SshServer.detail
                    : getString(ss == SshServer.State.STARTING ? R.string.setup_remote_starting : R.string.setup_remote_stopped),
                    12, ss == SshServer.State.ERROR ? ERR : MUTED);
            stt.setPaddingRelative(dp(this, 8), 0, 0, 0);
            st.addView(stt, weight1());
            rcc.addView(st, full());
            if (ss == SshServer.State.ACTIVE) {
                LinearLayout how = column(this);
                how.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 16));
                how.addView(text(this, getString(R.string.setup_ssh_how), 13, MUTED));
                // the one-time code is made when the command is copied, and masked here
                String shown = SshServer.command(this, "••••••••");
                if (shown != null) command(how, "ssh", shown, "Buddy SSH", () -> SshServer.command(this, SshServer.newCode()), null);
                rcc.addView(how, full());
            }
        }
        addCard(rcc);

        // chats from the Termux days: their conversations stayed in Termux, so agents can't continue them
        final java.util.List<Sessions.Session> old = termuxChats(this);
        if (!old.isEmpty()) {
            LinearLayout oc = card();
            LinearLayout r = listRow(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            LinearLayout t = column(this);
            t.addView(title(this, getString(R.string.setup_old_chats_title), 15));
            t.addView(text(this, getResources().getQuantityString(R.plurals.setup_old_chats_body, old.size(), old.size()),
                    13, MUTED));
            r.addView(t, weight1());
            r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> confirmSheet(this,
                    getResources().getQuantityString(R.plurals.setup_old_chats_remove, old.size(), old.size()),
                    getString(R.string.setup_old_chats_remove_body), getString(R.string.setup_remove), true, () -> {
                        ChatHub hub = ChatHub.get(this);
                        for (Sessions.Session s : old) hub.delete(s);
                        Toast.makeText(this, R.string.setup_removed, Toast.LENGTH_SHORT).show();
                        render();
                    }));
            oc.addView(r, full());
            addCard(oc);
        }

    }

    /** Voice, when Buddy speaks: whether it reads replies aloud, with which voice, and what goes with it. */
    private void readAloudSection() {
        LinearLayout g = section(getString(R.string.voice_buddy_speaks), 16);
        final boolean speak = Prefs.speakReplies(this);
        g.addView(switchRow(this, getString(R.string.setup_read_aloud), getString(R.string.setup_read_aloud_info),
                speak, on -> {
                    Prefs.setSpeakReplies(this, on);
                    if (!on) Voice.stopSpeaking();
                    render();
                }));
        String speech = Prefs.speechEngine(this);
        pickRow(g, R.string.setup_voice, "phone".equals(speech) ? getString(R.string.voice_output_phone_short)
                : "chatgpt".equals(speech) ? getString(R.string.agents_on_chatgpt) : null, null, new String[][]{
                {"phone", getString(R.string.setup_voice_phone), getString(R.string.setup_voice_output_phone)},
                {"chatgpt", "ChatGPT", getString(R.string.setup_voice_output_chatgpt)},
                {"elevenlabs", "ElevenLabs", getString(R.string.setup_voice_output_elevenlabs)},
                {"server", getString(R.string.setup_voice_server), getString(R.string.setup_voice_output_server)}},
                speech, v -> Prefs.setSpeechEngine(this, v));
        if ("phone".equals(speech)) {
            // which installed engine reads (Marmalade, Google…): by default the phone's own choice, followed when it changes
            String pkg = Voice.wantedEngine(this); // (drops a pin whose engine is gone)
            String pinned = Prefs.ttsEngine(this);
            String name = pkg == null || pkg.isEmpty() ? getString(R.string.setup_tts_system_default)
                    : (pinned.isEmpty() ? getString(R.string.setup_tts_system_default) + " · " + Voice.engineLabel(this, pkg)
                    : Voice.engineLabel(this, pkg));
            g.addView(linkRow(this, getString(R.string.setup_tts_engine), name, null, v -> ttsEngineSheet()));
        }
        if ("elevenlabs".equals(speech)) elevenLabsRows(g);
        if ("server".equals(speech)) speechServerRow(g);
        if ("chatgpt".equals(speech)) pickRow(g, R.string.voice_chatgpt_voice, null, null, CodexSpeech.VOICES, Prefs.speechVoice(this), v -> {
            Prefs.setSpeechVoice(this, v);
            sample();
        });
        LinearLayout pauseMedia = infoSwitchRow(this, getString(R.string.setup_pause_media), getString(R.string.voice_pause_short),
                getString(R.string.setup_pause_media_info), speak && Prefs.pauseMediaForSpeech(this),
                on -> {
                    Prefs.setPauseMediaForSpeech(this, on);
                    if (on) mediaAccess();
                });
        onlyWhileSpeaking(pauseMedia, speak);
        g.addView(pauseMedia);
        fullRows("voice cards", g);
    }

    /** A sentence in the voice just chosen. */
    private void sample() {
        Voice.stopSpeaking();
        Voice.speak(this, getString(R.string.setup_voice_sample, Prefs.assistant(this)));
    }

    /** Pausing media was switched on: Buddy sees what plays through notification access, so that comes next if it's off. */
    private void mediaAccess() {
        if (NotificationWatcher.enabled(this)) return;
        RulesActivity.openAccess(this, null, () ->
                Toast.makeText(this, R.string.rules_access_off_title, Toast.LENGTH_LONG).show()); // (nothing is paused then)
    }

    /**
     * A row that only does something while replies are read aloud: without it, it shows as off, greyed out and not
     * tappable; what the user chose is kept and comes back with it.
     */
    void onlyWhileSpeaking(LinearLayout r, boolean speak) {
        r.setAlpha(speak ? 1f : 0.4f);
        r.setEnabled(speak);
        r.setClickable(speak);
    }

    /** Safety and approvals: what agents may do in which app, notifications, Linux tools, Buddy's own screens. */
    private void safetySection() {
        LinearLayout apps = section(Edition.FULL ? getString(R.string.safety_apps) : null, 16);
        apps.addView(linkRow(this, getString(R.string.setup_app_permissions), getString(R.string.setup_app_permissions_short), null,
                v -> startActivity(new Intent(this, AppPermissionsActivity.class))));
        fullRows("new apps", apps);

        LinearLayout notices = section(getString(R.string.walk_notify), 16);
        int on = rulesRunning(), all = Rules.all(this).size();
        notices.addView(linkRow(this, getString(R.string.setup_rules), getString(R.string.setup_rules_short),
                all == 0 ? null : on == 0 ? getString(R.string.rules_tag_off) : getString(R.string.safety_rules_on, on),
                v -> startActivity(new Intent(this, RulesActivity.class))));
        notices.addView(protect(infoSwitchRow(this, getString(R.string.setup_notice_reply), getString(R.string.setup_notice_reply_short),
                getString(R.string.setup_notice_reply_info), Prefs.noticeReply(this), now -> Prefs.setNoticeReply(this, now))));

        LinearLayout linux = section(getString(R.string.check_linux), 16);
        final boolean dev = Prefs.devMode(this);
        LinearLayout tools = column(this);
        tools.addView(protect(infoSwitchRow(this, getString(R.string.setup_dev_mode), getString(R.string.setup_dev_mode_short),
                getString(R.string.setup_dev_mode_info), dev, now -> {
                    Prefs.setDevMode(this, now);
                    render();
                })), full());
        if (dev) { // (right under its switch: what it means while it's on)
            LinearLayout.LayoutParams wp = full();
            wp.setMargins(dp(this, 12), 0, dp(this, 12), dp(this, 12));
            tools.addView(warning(this, getString(R.string.setup_dev_mode_warning)), wp);
        }
        linux.addView(tools);
        if (Linux.installed(this)) { // what is in Buddy's Linux, and the way to get files in and out of it
            linux.addView(linkRow(this, getString(R.string.files_title), getString(R.string.files_row_info), null,
                    v -> startActivity(new Intent(this, FilesActivity.class))));
        }
        fullRows("agents tap", list);
    }

    /** Background and automation: background mode, scheduled tasks and routines (the background browser follows). */
    private void automationSection() {
        LinearLayout g = section(null, 68);
        fullRows("background", g);
        g.addView(lead(linkRow(this, getString(R.string.schedules_title), getString(R.string.schedules_row), null,
                v -> startActivity(new Intent(this, SchedulesActivity.class))), iconTile(this, R.drawable.ms_schedule)));
        fullRows("routines", g);
    }

    /** MCP servers and skills: what agents get on top of the phone tools. */
    private void connectionsSection() {
        LinearLayout ex = rowGroup(this, CARD, 68);
        ex.addView(toolsRow(), full());
        ex.addView(mcpRow(), full());
        if (Edition.PLAY) Edition.toolProviderRow(this, ex);
        ex.addView(skillsRow(), full());
        // (watches come in over Bluetooth, also with the switch for browsers off)
        int watches = WatchLink.watches(this).size(), paired = watches + (WebDevices.on(this) ? WebDevices.devices(this).size() : 0);
        boolean others = WebDevices.on(this) || watches > 0;
        ex.addView(toolLink(R.drawable.ms_devices, getString(R.string.web_title), !others ? getString(R.string.web_row)
                : getResources().getQuantityString(R.plurals.web_row_paired, paired, paired), OtherDevicesActivity.class), full());
        addCard(ex);
    }

    /** Backup and about: backup, storage, updates, help, the setup check, the licences and the privacy policy. */
    private void aboutSection() {
        LinearLayout g = section(null, 16);
        g.addView(linkRow(this, getString(R.string.backup_title), getString(R.string.backup_row), null,
                v -> startActivity(new Intent(this, BackupActivity.class))));
        g.addView(linkRow(this, getString(R.string.storage_title), getString(R.string.storage_row), null,
                v -> startActivity(new Intent(this, StorageActivity.class))));
        fullRows("updates", g);
        g.addView(linkRow(this, getString(R.string.setup_help), getString(R.string.setup_help_info), null, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Edition.GUIDE_URL)));
            } catch (Exception ignored) {
            }
        }));
        g.addView(linkRow(this, getString(R.string.check_title), getString(R.string.check_info), null,
                v -> startActivity(new Intent(this, CheckActivity.class))));
        LinearLayout legal = section(null, 16);
        legal.addView(linkRow(this, getString(R.string.setup_licences), null, null, v -> licences()));
        legal.addView(linkRow(this, getString(R.string.setup_privacy_policy), null, null, v -> openUrl(Edition.PRIVACY_URL)));
        TextView ver = monoText(this, "buddy " + BuildInfo.VERSION + " · " + getPackageName(), 12, MUTED);
        ver.setGravity(Gravity.CENTER);
        ver.setTextIsSelectable(true); // (for a report)
        ver.setPaddingRelative(dp(this, 20), dp(this, 24), dp(this, 20), 0);
        list.addView(ver, full());
    }

    // ------------------------------------------------------------- setup card

    Step step(String title, String body, Boolean done, String action, View.OnClickListener l,
              String action2, View.OnClickListener l2) {
        Step s = new Step();
        s.title = title;
        s.body = body;
        s.done = done;
        s.action = action;
        s.l = l;
        s.action2 = action2;
        s.l2 = l2;
        return s;
    }

    /** A line of the setup card that opens something, 44dp high. */
    private View cardLink(String label, View.OnClickListener l) {
        TextView t = text(this, label, 14, ACCENT_TEXT);
        t.setTypeface(sans(this, 600));
        t.setMinHeight(dp(this, 44));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackgroundResource(ripple(this, false));
        t.setOnClickListener(l);
        return t;
    }

    private void setupCard(Step[] steps) {
        int done = 0, next = -1;
        for (int i = 0; i < steps.length; i++) {
            if (Boolean.TRUE.equals(steps[i].done)) done++;
            else if (next < 0) next = i;
        }
        boolean complete = next < 0;
        boolean open = setupOpen != null ? setupOpen : !complete;

        LinearLayout c = card();
        c.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        LinearLayout head = row(this);
        head.addView(title(this, getString(R.string.setup_card_title), 17));
        TextView n = monoText(this, done + "/" + steps.length, 12, complete ? OK : ACCENT_TEXT);
        n.setTypeface(mono(this, 600));
        n.setPaddingRelative(dp(this, 8), dp(this, 2), 0, 0);
        head.addView(n, weight1());
        head.addView(icon(this, open ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, MUTED, 22));
        head.setOnClickListener(v -> {
            setupOpen = !open;
            render();
        });
        c.addView(head, full());

        FrameLayout bar = new FrameLayout(this);
        bar.setBackground(rounded(this, CARD2, 3));
        View fill = new View(this);
        fill.setBackground(rounded(this, complete ? OK : ACCENT, 3));
        bar.addView(fill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        final int doneF = done;
        bar.post(() -> {
            FrameLayout.LayoutParams fp = (FrameLayout.LayoutParams) fill.getLayoutParams();
            fp.width = bar.getWidth() * doneF / steps.length;
            fill.setLayoutParams(fp);
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6));
        bp.topMargin = dp(this, 10);
        c.addView(bar, bp);

        if (!complete || open) { // with setup done, the opened card still offers the guide: to pick another agent
            // or a local model the guided way. It then starts at the choice of agent, not at its last step.
            c.addView(cardLink(getString(R.string.setup_open_guide),
                    v -> startActivity(new Intent(this, OnboardingActivity.class).putExtra("again", complete))), full());
        }
        if (!open) {
            TextView s = text(this, complete ? getString(R.string.setup_all_set)
                    : getString(R.string.setup_next_step, steps[next].title), 13, MUTED);
            s.setPaddingRelative(0, dp(this, 10), 0, 0);
            c.addView(single(s));
        } else {
            for (int i = 0; i < steps.length; i++) {
                Step st = steps[i];
                boolean isDone = Boolean.TRUE.equals(st.done), isNext = i == next;
                LinearLayout r = row(this);
                r.setGravity(Gravity.TOP);
                r.setPaddingRelative(0, dp(this, 14), 0, 0);
                FrameLayout circle = new FrameLayout(this);
                if (isDone) {
                    circle.setBackground(oval(OK));
                    ImageView ck = icon(this, R.drawable.ms_check, BG, 16);
                    circle.addView(ck, new FrameLayout.LayoutParams(dp(this, 16), dp(this, 16), Gravity.CENTER));
                } else {
                    circle.setBackground(outlined(this, 0x00000000, 12, isNext ? ACCENT : CARD2, 2));
                    TextView num = monoText(this, String.valueOf(i + 1), 12, isNext ? ACCENT_TEXT : MUTED);
                    num.setTypeface(mono(this, 600));
                    num.setGravity(Gravity.CENTER);
                    circle.addView(num, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT));
                }
                r.addView(circle, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));
                LinearLayout col = column(this);
                col.setPaddingRelative(dp(this, 12), dp(this, 2), 0, 0);
                TextView t = title(this, st.title, 15);
                if (!isDone && !isNext) t.setTextColor(MUTED);
                col.addView(t);
                if (isNext) {
                    View b = st.installing != null ? new UpdateSheet.Status(this, st.installing, null) : text(this, st.body, 14, MUTED);
                    b.setPaddingRelative(0, dp(this, st.installing != null ? 10 : 4), 0, 0);
                    col.addView(b, full());
                    if (st.action != null || st.action2 != null) {
                        LinearLayout btns = row(this);
                        if (st.action != null) {
                            Button a = button(this, st.action, true);
                            a.setOnClickListener(st.l);
                            btns.addView(a, wrap());
                        }
                        if (st.action2 != null) {
                            Button a2 = button(this, st.action2, false);
                            a2.setOnClickListener(st.l2);
                            LinearLayout.LayoutParams a2p = wrap();
                            if (st.action != null) {
                                btns.setOrientation(LinearLayout.VERTICAL); // two buttons side by side don't fit
                                btns.setGravity(Gravity.START);
                                a2p.topMargin = dp(this, 8);
                            }
                            btns.addView(a2, a2p);
                        }
                        LinearLayout.LayoutParams bt = full();
                        bt.topMargin = dp(this, 10);
                        col.addView(btns, bt);
                    }
                }
                r.addView(col, weight1());
                c.addView(r, full());
            }
        }
        // the permissions Buddy still needs, one screen after another (Check Buddy walks them): last, and not when the
        // step above asks for that very one
        java.util.List<String> missing = SetupState.missing(this);
        String asked = next < 0 || !open || steps[next].permission == null ? "" : steps[next].permission;
        if (missing.size() > (missing.contains(asked) ? 1 : 0)) {
            LinearLayout.LayoutParams wp = full();
            wp.topMargin = dp(this, 8);
            c.addView(cardLink(getString(R.string.setup_missing_permissions, missing.size()),
                    v -> startActivity(new Intent(this, CheckActivity.class).putExtra("walk", true))), wp);
        }
        LinearLayout.LayoutParams p = full();
        p.setMargins(dp(this, 16), dp(this, complete ? 20 : 14), dp(this, 16), 0);
        list.addView(c, p);
        if (complete) setupDone = c;
    }

    // ----------------------------------------------------------- appearance

    View fieldLabel(String s, String right) {
        LinearLayout r = row(this);
        r.addView(title(this, s, 15), weight1());
        if (right != null) r.addView(monoText(this, right, 12, MUTED));
        return r;
    }

    private View swatches() {
        LinearLayout r = row(this);
        int current = Prefs.accent(this);
        boolean wallpaper = Prefs.accentFromWallpaper(this);
        boolean preset = wallpaper;
        for (String[] a : Theme.accents(this)) {
            int col = Theme.parse(a[0], 0xFFD97757);
            boolean on = col == current && !wallpaper;
            preset |= on;
            r.addView(swatch(col, on, 0, a[1], v -> {
                Prefs.setAccent(this, col);
                themeChanged();
            }), new LinearLayout.LayoutParams(0, dp(this, 40), 1));
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) { // the phone's own accent, from the wallpaper: it follows it
            r.addView(swatch(getColor(android.R.color.system_accent1_500) | 0xFF000000, wallpaper, R.drawable.ms_image,
                    getString(R.string.setup_wallpaper_colour), v -> {
                        Prefs.setAccentFromWallpaper(this);
                        themeChanged();
                    }), new LinearLayout.LayoutParams(0, dp(this, 40), 1));
        }
        r.addView(swatch(preset ? CARD2 : current, !preset, preset ? R.drawable.ms_add : 0,
                getString(R.string.setup_custom_colour), v -> customAccent()), new LinearLayout.LayoutParams(0, dp(this, 40), 1));
        return r;
    }

    private View swatch(int color, boolean on, int iconRes, String desc, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        f.setContentDescription(desc);
        View dotV = new View(this);
        // a circle as wide as its place in the row allows: with less than 40 dp for it, the ring's sides were cut off
        FrameLayout ring = new FrameLayout(this) {
            @Override
            protected void onMeasure(int w, int h) {
                int side = Math.min(dp(SetupActivity.this, 40), MeasureSpec.getSize(w));
                android.view.ViewGroup.LayoutParams d = dotV.getLayoutParams();
                d.width = d.height = Math.max(0, Math.min(dp(SetupActivity.this, 30), side - dp(SetupActivity.this, 8)));
                int s = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
                super.onMeasure(s, s);
            }
        };
        if (on) ring.setBackground(outlined(this, 0x00000000, 20, TEXT, 2));
        dotV.setBackground(oval(color));
        ring.addView(dotV, new FrameLayout.LayoutParams(dp(this, 30), dp(this, 30), Gravity.CENTER));
        if (iconRes != 0) {
            ImageView ic = icon(this, iconRes, color == CARD2 ? MUTED : 0xFFFFFFFF, 18);
            ring.addView(ic, new FrameLayout.LayoutParams(dp(this, 18), dp(this, 18), Gravity.CENTER));
        }
        f.addView(ring, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(this, 40), Gravity.CENTER));
        f.setOnClickListener(l);
        return f;
    }

    private void customAccent() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_custom_accent_title), 18));
        TextView s = text(this, getString(R.string.setup_custom_accent_hint), 13, MUTED);
        s.setPaddingRelative(0, dp(this, 2), 0, dp(this, 12));
        c.addView(s);
        LinearLayout r = row(this);
        final View preview = new View(this);
        preview.setBackground(oval(Prefs.accent(this)));
        r.addView(preview, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        final EditText et = new EditText(this);
        Ui.caret(et);
        et.setText(Theme.hex(Prefs.accent(this)));
        et.setTextColor(TEXT);
        et.setTypeface(mono(this, 400));
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams ep = weight1();
        ep.setMarginStart(dp(this, 12));
        r.addView(et, ep);
        Button apply = button(this, getString(R.string.setup_apply), true);
        LinearLayout.LayoutParams app = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        app.setMarginStart(dp(this, 8));
        r.addView(apply, app);
        c.addView(r, full());
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int d) {
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int d) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                String h = e.toString().trim();
                boolean ok = h.replace("#", "").length() == 6;
                int col = ok ? Theme.parse(h, 0) : 0;
                ok &= col != 0;
                preview.setBackground(oval(ok ? col : CARD2));
                apply.setEnabled(ok);
                apply.setAlpha(ok ? 1f : 0.4f);
            }
        });
        final Dialog d = bottomSheet(this, c);
        apply.setOnClickListener(v -> {
            int col = Theme.parse(et.getText().toString().trim(), 0);
            if (col == 0) return;
            d.dismiss();
            Prefs.setAccent(this, col);
            themeChanged();
        });
        d.show();
    }

    /** What the user calls the assistant: a name of their own, or none for Buddy. */
    private void nameSheet() {
        LinearLayout c = protect(column(this)); // (it goes into the agents' instructions: only the user writes there)
        c.addView(title(this, getString(R.string.setup_name), 18));
        final EditText et = mirrorField(Prefs.assistantName(this), "Buddy");
        et.setTypeface(sans(this, 400));
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(AssistantName.MAX)});
        labelled(c, R.string.setup_name_info, et);
        Button save = button(this, getString(R.string.rules_save), true);
        c.addView(save, topGap(12));
        final Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            Prefs.setAssistantName(this, et.getText().toString());
            WebDevices.changed();
            d.dismiss();
            render();
        });
        d.show();
    }

    // ------------------------------------------------------- download server

    /** "Default", "USTC · Mainland China", or the user's own address. */
    private String mirrorLabel(Mirrors.M m) {
        if (m.id.isEmpty()) return getString(R.string.setup_mirror_default);
        if (Mirrors.CUSTOM.equals(m.id)) return m.alpine;
        return m.name + " · " + getString(m.region);
    }

    private void chooseMirror(String id) {
        Prefs.setMirror(this, id);
        new Thread(() -> Mirrors.apply(getApplicationContext())).start();
        render();
    }

    /** The servers to pick from: the default, the mirrors by country, the user's own. */
    private void mirrorSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_mirror), 18));
        TextView info = text(this, getString(R.string.setup_mirror_info) + " " + getString(R.string.setup_mirror_models), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
        c.addView(info);
        final Dialog[] d = new Dialog[1];
        final String now = Mirrors.current(this).id;
        for (Mirrors.M m : Mirrors.ALL) {
            String sub = m.id.isEmpty() ? getString(R.string.setup_mirror_default_sub)
                    : getString(m.region) + (m.npm.isEmpty() ? "" : " · npm: " + Uri.parse(m.npm).getHost());
            c.addView(mirrorChoice(m.id.isEmpty() ? getString(R.string.setup_mirror_default) : m.name, sub, m.id.equals(now), v -> {
                d[0].dismiss();
                chooseMirror(m.id);
            }), full());
        }
        String own = Prefs.mirrorCustom(this, false);
        c.addView(mirrorChoice(getString(R.string.setup_mirror_custom), own.isEmpty()
                ? getString(R.string.setup_mirror_custom_sub) : own, Mirrors.CUSTOM.equals(now), v -> {
            d[0].dismiss();
            customMirror();
        }), full());
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private View mirrorChoice(String name, String sub, boolean on, View.OnClickListener l) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        LinearLayout t = column(this);
        t.addView(title(this, name, 15));
        TextView s = text(this, sub, 13, MUTED);
        s.setMaxLines(2);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(s);
        r.addView(t, weight1());
        if (on) r.addView(icon(this, R.drawable.ms_check, ACCENT, 22));
        r.setOnClickListener(l);
        return r;
    }

    /** The user's own server: an Alpine mirror's address and, if they have one, an npm registry. */
    private void customMirror() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_mirror_custom), 18));
        c.addView(fieldLabel(getString(R.string.setup_mirror_custom_alpine), null), topGap(12));
        final EditText alpine = mirrorField(Prefs.mirrorCustom(this, false), "https://mirror.example.org/alpine");
        c.addView(alpine, topGap(6));
        c.addView(text(this, getString(R.string.setup_mirror_custom_alpine_hint), 13, MUTED), topGap(6));
        c.addView(fieldLabel(getString(R.string.setup_mirror_custom_npm), null), topGap(16));
        final EditText npm = mirrorField(Prefs.mirrorCustom(this, true), "https://registry.npmjs.org/");
        c.addView(npm, topGap(6));
        Button apply = button(this, getString(R.string.setup_apply), true);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        ap.topMargin = dp(this, 16);
        c.addView(apply, ap);
        final Dialog d = bottomSheet(this, c);
        apply.setOnClickListener(v -> {
            String a = Mirrors.address(alpine.getText().toString());
            String n = Mirrors.npm(npm.getText().toString());
            if (a == null || n == null) {
                Toast.makeText(this, R.string.setup_mirror_custom_bad, Toast.LENGTH_LONG).show();
                return;
            }
            d.dismiss();
            Prefs.setMirrorCustom(this, a, n);
            chooseMirror(Mirrors.CUSTOM);
        });
        d.show();
    }

    /** The account's ElevenLabs voices, once loaded (for the voice picker). */
    private static java.util.List<String[]> elevenVoices;

    /**
     * ElevenLabs as the voice (issue #98): Sign in (ElevenLabs' own sign-in makes a key), or paste a key; once signed
     * in, the voice and Sign out.
     */
    private void elevenLabsRows(LinearLayout g) {
        if (!ElevenLabs.signedIn(this)) {
            LinearLayout vc = padded(g);
            boolean busy = ElevenLabs.signingIn();
            Button in = button(this, getString(busy ? R.string.voice_elevenlabs_cancel : R.string.voice_elevenlabs_sign_in), true);
            in.setOnClickListener(v -> {
                if (ElevenLabs.signingIn()) {
                    ElevenLabs.stopExpecting();
                    ElevenLabs.cancelSignIn();
                    return;
                }
                // a key an earlier try's approval page left on the clipboard: taken, no second key made
                ElevenLabs.expectKey();
                if (ElevenLabs.takeFromClipboard(this)) {
                    android.widget.Toast.makeText(this, R.string.voice_elevenlabs_signed_in, android.widget.Toast.LENGTH_SHORT).show();
                    render();
                    return;
                }
                if (!ElevenLabs.begin()) return; // (a second tap while the first starts)
                render(); // (Cancel at once)
                final android.content.Context app = getApplicationContext();
                new Thread(() -> {
                    String err = ElevenLabs.signIn(app);
                    runOnUiThread(() -> {
                        // (the key may be on the clipboard, put there by the approval page: taken first, and only
                        // readable with Buddy in front; away, it all waits until the user is back)
                        if (err != null) {
                            elevenPending = err;
                            if (hasWindowFocus()) elevenBack();
                        }
                        render();
                    });
                }, "elevenlabs-sign-in").start();
                in.postDelayed(this::render, 300);
            });
            vc.addView(in, full());
            if (busy) vc.addView(text(this, getString(R.string.voice_elevenlabs_signing_in), 13, MUTED), topGap(8));
            Button paste = button(this, getString(R.string.voice_elevenlabs_paste_key), false);
            paste.setOnClickListener(v -> elevenKeySheet());
            vc.addView(paste, topGap(8));
            return;
        }
        String name = Prefs.elevenVoiceName(this);
        g.addView(linkRow(this, getString(R.string.voice_elevenlabs_voice), null,
                name.isEmpty() ? getString(R.string.voice_elevenlabs_pick) : name, v -> {
            final android.content.Context app = getApplicationContext();
            new Thread(() -> {
                String err = null;
                try {
                    elevenVoices = ElevenLabs.voices(app);
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String why = err;
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (why != null) messageSheet(this, getString(R.string.voice_elevenlabs_voice), why, getString(R.string.common_close), false, null);
                    else elevenVoiceSheet();
                });
            }, "elevenlabs-voices").start();
        }));
        g.addView(linkRow(this, getString(R.string.voice_elevenlabs_sign_out), null, null,
                v -> confirmSheet(this, getString(R.string.voice_elevenlabs_sign_out_title), getString(R.string.voice_elevenlabs_sign_out_info),
                        getString(R.string.signin_sign_out), true, () -> {
                            ElevenLabs.signOut(this);
                            render();
                        })));
    }

    /** The user's own speech server: its address, or the way to set one up; a tap opens the sheet. */
    private void speechServerRow(LinearLayout g) {
        String url = SpeechServer.saved(this)[0];
        g.addView(linkRow(this, getString(url.isEmpty() ? R.string.voice_server_set_up : R.string.setup_voice_server), url, null,
                v -> speechServerSheet()));
    }

    /** Where the user's speech server is and what it needs; saving reads the sample, so a wrong address says so at once. */
    private void speechServerSheet() {
        String[] now = SpeechServer.saved(this);
        LinearLayout c = column(this);
        sheetTitle(c, getString(now[0].isEmpty() ? R.string.voice_server_set_up : R.string.setup_voice_server),
                getString(R.string.voice_server_info));
        final EditText url = mirrorField(now[0], "http://my-server:8880/v1");
        final EditText key = mirrorField("", getString(R.string.api_keys_key_optional_hint));
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        final EditText model = mirrorField(now[1], "tts-1");
        final EditText voice = mirrorField(now[2], "alloy");
        // a saved key stays with its host only: the field says so for the address as it is typed
        final Runnable hint = () -> key.setHint(getString(SpeechServer.hasKey(this)
                && SpeechServer.sameServer(this, url.getText().toString().trim())
                ? R.string.api_keys_key_keep_hint : R.string.api_keys_key_optional_hint));
        hint.run();
        url.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                hint.run();
            }
        });
        labelled(c, R.string.voice_server_address, url);
        labelled(c, R.string.api_keys_key_hint, key);
        labelled(c, R.string.chat_model, model);
        labelled(c, R.string.setup_voice, voice);
        Button save = button(this, getString(R.string.voice_server_save), true);
        Button remove = dangerButton(this, getString(R.string.setup_remove));
        final Dialog d = footerSheet(this, c, now[0].isEmpty() ? sheetButtons(this, save) : sheetButtons(this, remove, save),
                true); // (agents never see or change where replies go, or the key)
        save.setOnClickListener(v -> {
            String address = url.getText().toString().trim();
            if (!SpeechServer.addressOk(address)) {
                url.requestFocus();
                Toast.makeText(this, R.string.signin_api_base_bad, Toast.LENGTH_LONG).show();
                return;
            }
            Voice.stopSpeaking();
            try {
                SpeechServer.save(this, address, model.getText().toString().trim(), voice.getText().toString().trim(),
                        key.getText().toString().trim());
            } catch (Exception e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                return;
            }
            d.dismiss();
            render();
            Voice.speak(this, getString(R.string.setup_voice_sample, Prefs.assistant(this)));
        });
        remove.setOnClickListener(v -> confirmSheet(this, getString(R.string.voice_server_remove_title), now[0],
                getString(R.string.setup_remove), true, true, () -> {
                    Voice.stopSpeaking();
                    SpeechServer.remove(this);
                    d.dismiss();
                    render();
                }));
        d.show();
    }

    /** A field with its name over it, which stays once something is written in it. */
    private void labelled(LinearLayout into, int name, EditText field) {
        TextView t = text(this, getString(name), 13, MUTED);
        field.setId(View.generateViewId());
        t.setLabelFor(field.getId());
        into.addView(t, topGap(14));
        into.addView(field, topGap(4));
    }

    private void elevenVoiceSheet() {
        List<String[]> voices = elevenVoices == null ? new ArrayList<>() : elevenVoices;
        PickSheet.show(this, getString(R.string.voice_elevenlabs_voice), null, names(voices), Prefs.elevenVoiceId(this), null, false, id -> {
            for (String[] v : voices) if (v[0].equals(id)) Prefs.setElevenVoice(this, v[0], v[1]);
            render();
            sample();
        }, null);
    }

    /** {value, name} of each, without what else such a list has. */
    private static String[][] names(List<String[]> list) {
        String[][] out = new String[list.size()][];
        for (int i = 0; i < out.length; i++) out[i] = new String[]{list.get(i)[0], list.get(i)[1]};
        return out;
    }

    /** Which installed engine the phone's voice reads with: the phone's default, or one pinned here. */
    private void ttsEngineSheet() {
        Voice.wantedEngine(this); // (drops a pin whose engine is gone)
        String sys = Voice.systemEngine(this);
        List<String[]> engines = new ArrayList<>(Voice.engines(this));
        engines.add(0, new String[]{"", getString(R.string.setup_tts_system_default) + (sys == null ? "" : " · " + Voice.engineLabel(this, sys))});
        PickSheet.show(this, getString(R.string.setup_tts_engine), getString(R.string.setup_tts_engine_info), names(engines),
                Prefs.ttsEngine(this), null, false, v -> {
                    Prefs.setTtsEngine(this, v);
                    sample();
                    render();
                }, null);
    }

    private void elevenKeySheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.voice_elevenlabs_paste_key), 18));
        c.addView(text(this, getString(R.string.voice_elevenlabs_paste_info), 13, MUTED), topGap(8));
        final EditText et = mirrorField("", "sk_…");
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c.addView(et, topGap(12));
        Button save = button(this, getString(R.string.voice_elevenlabs_save_key), true);
        c.addView(save, topGap(12));
        Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String k = et.getText().toString().trim();
            if (k.isEmpty()) return;
            try {
                ElevenLabs.saveKey(this, k);
            } catch (Exception e) {
                android.widget.Toast.makeText(this, String.valueOf(e.getMessage()), android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            d.dismiss();
            render();
        });
        d.show();
    }

    private EditText mirrorField(String value, String hint) {
        EditText et = new EditText(this);
        Ui.caret(et);
        et.setText(value);
        et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTypeface(mono(this, 400));
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        return et;
    }

    // ---------------------------------------------------------------- Parakeet (voice input on this phone)

    private final android.os.Handler pkMain = new android.os.Handler(android.os.Looper.getMainLooper());
    /** The download's line and bar, updated in place (the page doesn't jump while it goes on). */
    private TextView pkStatus;
    private android.widget.ProgressBar pkBar;
    /** The row was drawn while Parakeet downloaded (else while a model on this phone did, which greys out Download). */
    private boolean pkGoing;
    private final Runnable pkTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (!pkGoing) { // a model on this phone downloads: Download turns back on when it ends
                if (OnPhonePanel.busy == null) render();
                else pkMain.postDelayed(this, 1000);
                return;
            }
            if (!Parakeet.busy) { // it ended: the row shows how
                render();
                return;
            }
            int pct = parakeetPct();
            if (pkStatus != null) pkStatus.setText(getString(R.string.onphone_downloading, pct));
            if (pkBar != null) pkBar.setProgress(pct);
            pkMain.postDelayed(this, 1000);
        }
    };

    private int parakeetPct() {
        return (int) Math.min(100, Parakeet.progress(this) * 100 / Parakeet.size());
    }

    /** Parakeet's model under Settings → Voice: download (with its progress), cancel, remove. */
    private void parakeetRow(LinearLayout vc) {
        LinearLayout box = column(this);
        box.setBackground(outlined(this, 0x00000000, 14, OUTLINE, 1));
        box.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 12), dp(this, 12));
        LinearLayout head = row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = column(this);
        names.addView(text(this, Parakeet.NAME, 15, TEXT));
        names.addView(monoText(this, getString(R.string.onphone_size_license,
                android.text.format.Formatter.formatShortFileSize(this, Parakeet.size()), Parakeet.LICENSE), 12, MUTED));
        head.addView(names, weight1());
        final boolean have = Parakeet.downloaded(this), going = Parakeet.busy;
        boolean free = OnPhonePanel.busy == null; // one download at a time, the models on this phone's included
        Button b = going ? outlinedButton(this, getString(R.string.onphone_cancel), TEXT)
                : have ? outlinedButton(this, getString(R.string.onphone_delete), ERR)
                : button(this, getString(R.string.onphone_download), free);
        b.setEnabled(going || have || free);
        b.setOnClickListener(v -> {
            if (going) {
                Parakeet.cancelDownload(this);
            } else if (have) {
                confirmSheet(this, getString(R.string.onphone_delete_title, "Parakeet"), getString(R.string.parakeet_delete_text),
                        getString(R.string.onphone_delete), true, () -> Parakeet.delete(this, this::render));
            } else {
                parakeetStart();
            }
        });
        head.addView(b, wrap());
        box.addView(head, full());
        pkStatus = null;
        pkBar = null;
        String status = null;
        int color = MUTED;
        if (going) {
            status = getString(R.string.onphone_downloading, parakeetPct());
            pkBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pkBar.setMax(100);
            pkBar.setProgress(parakeetPct());
            pkBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6));
            bp.topMargin = dp(this, 8);
            box.addView(pkBar, bp);
        } else if (have) {
            status = getString(R.string.onphone_downloaded);
            color = OK;
        } else if (Parakeet.failed != null) {
            status = getString(R.string.onphone_failed, Parakeet.failed);
            color = ERR;
        }
        if (status != null) {
            TextView st = text(this, status, 12, color);
            st.setPaddingRelative(0, dp(this, 6), 0, 0);
            box.addView(st, full());
            if (going) pkStatus = st;
        }
        long ram = OnPhone.ram(this);
        if (ram > 0 && ram < 6L * 1024 * 1024 * 1024) { // it may be closed for memory (nothing is refused)
            TextView lm = text(this, getString(R.string.parakeet_low_memory,
                    android.text.format.Formatter.formatShortFileSize(this, ram)), 12, MUTED);
            lm.setPaddingRelative(0, dp(this, 6), 0, 0);
            box.addView(lm, full());
        }
        vc.addView(box, full());
        TextView src = text(this, downloadNote(this, Mirrors.source(this, getString(R.string.parakeet_source))), 13, MUTED);
        src.setPaddingRelative(0, dp(this, 8), 0, 0);
        vc.addView(src, full());
        pkMain.removeCallbacks(pkTick);
        pkGoing = going;
        if (going || (!have && !free)) pkMain.postDelayed(pkTick, 1000);
    }

    /** Before the download: enough room, and a word first when it would go over mobile data. */
    private void parakeetStart() {
        long need = Math.max(0, Parakeet.size() - Parakeet.progress(this));
        long room = need + Parakeet.copyRoom(this); // (each file is copied out of Linux once it's checked)
        long free = Linux.root(this).getUsableSpace();
        if (free < room + 500L * 1024 * 1024) {
            Toast.makeText(this, getString(R.string.onphone_no_space, android.text.format.Formatter.formatShortFileSize(this, room),
                    android.text.format.Formatter.formatShortFileSize(this, free)), Toast.LENGTH_LONG).show();
            return;
        }
        askMetered(this, getString(R.string.onphone_metered_text, "Parakeet",
                android.text.format.Formatter.formatShortFileSize(this, need)), getString(R.string.onphone_download), this::parakeetGo);
    }

    private void parakeetGo() {
        if (!Linux.installed(this)) {
            Toast.makeText(this, R.string.helper_linux_missing, Toast.LENGTH_LONG).show();
            return;
        }
        if (Parakeet.busy || OnPhonePanel.busy != null) return;
        beginParakeet(this);
        render();
    }

    static void beginParakeet(android.content.Context c) {
        if (Parakeet.busy || OnPhonePanel.busy != null) return;
        Parakeet.busy = true;
        Parakeet.failed = null;
        Parakeet.cancelled = false;
        final android.content.Context app = c.getApplicationContext();
        new Thread(() -> {
            String err = Parakeet.download(app);
            if (err != null && !Parakeet.downloaded(app) && !Parakeet.cancelled) Parakeet.failed = err;
            Parakeet.busy = false;
        }, "parakeet-download").start();
    }

    // ---------------------------------------------------------------- helpers (FullSettings builds its rows with them too)

    LinearLayout card() {
        LinearLayout c = column(this);
        c.setBackground(rounded(this, CARD, 20));
        c.setClipToOutline(true);
        return c;
    }

    void addCard(View c) {
        LinearLayout.LayoutParams p = full();
        p.setMargins(dp(this, 16), dp(this, 4), dp(this, 16), 0);
        list.addView(c, p);
    }

    /** A group of rows (see Ui.rowGroup) at the end of the page, under its heading; null: none, only the space. */
    LinearLayout section(String heading, int textStartDp) {
        LinearLayout.LayoutParams p = inset(this);
        if (heading != null) list.addView(sectionLabel(this, heading), full());
        else p.topMargin = dp(this, list.getChildCount() == 0 ? 4 : 12);
        LinearLayout g = rowGroup(this, CARD, textStartDp);
        list.addView(g, p);
        return g;
    }

    /** A row of a group for something of its own shape (chips, a download): empty, with the rows' space around it. */
    LinearLayout padded(LinearLayout group) {
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        group.addView(c);
        return c;
    }

    View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    LinearLayout.LayoutParams lineParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1));
        p.leftMargin = p.rightMargin = dp(this, 16);
        return p;
    }

    LinearLayout.LayoutParams topGap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dpv);
        return p;
    }

    /** Chats with messages but no conversation folder in Buddy's Linux: they ran in Termux. */
    /** A fresh pairing code for the Codex session, to enter in ChatGPT on a phone or a computer. */
    /** The background browser (Browser): the switch, its state, the user's own tab and the sites it's signed in to. */
    private void browserSection() {
        browserShown = Browser.state + Browser.detail + Browser.version(this);
        LinearLayout group = section(getString(R.string.browser_section), 16);
        LinearLayout bc = column(this); // (one row: what is under the switch goes with it)
        bc.addView(switchRow(this, getString(R.string.browser_switch), Ui.downloadNote(this, getString(R.string.browser_switch_info)),
                Prefs.browser(this), on -> {
            Runnable set = () -> {
                Prefs.setBrowser(this, on);
                if (on) Browser.install(this); // the download, now rather than in the middle of a task
                else new Thread(Browser::stop).start();
                render();
            };
            if (on && !Browser.installed(this)) {
                render(); // (off until the download may start)
                askMetered(this, Browser.meteredNote(this), getString(R.string.onphone_download), set);
            } else set.run();
        }), full());
        if (Prefs.browser(this)) {
            LinearLayout st = row(this);
            st.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 12));
            Browser.State bs = Browser.state;
            boolean busy = bs == Browser.State.INSTALLING || bs == Browser.State.STARTING;
            st.addView(dot(this, bs == Browser.State.READY ? OK : bs == Browser.State.ERROR ? ERR : busy ? ACCENT : MUTED, 8));
            TextView stt = monoText(this, bs == Browser.State.ERROR ? Browser.detail
                    : getString(bs == Browser.State.INSTALLING ? R.string.browser_state_installing
                    : bs == Browser.State.STARTING ? R.string.browser_state_starting
                    : bs == Browser.State.READY ? R.string.browser_state_running
                    : Browser.installed(this) ? R.string.browser_state_idle : R.string.browser_state_not_installed)
                    + (Browser.version(this).isEmpty() ? "" : " · Chromium " + Browser.version(this)),
                    12, bs == Browser.State.ERROR ? ERR : MUTED);
            stt.setPaddingRelative(dp(this, 8), 0, 0, 0);
            st.addView(stt, weight1());
            bc.addView(st, full());
            LinearLayout how = column(this);
            how.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 16));
            how.addView(text(this, getString(R.string.browser_sign_in_help), 13, MUTED));
            LinearLayout btns = row(this);
            Button open = button(this, getString(R.string.browser_open), false);
            open.setOnClickListener(v -> startActivity(new Intent(this, BrowserActivity.class).putExtra("key", Browser.USER)));
            btns.addView(open, new LinearLayout.LayoutParams(0, dp(this, 44), 1));
            how.addView(btns, topGap(12));
            Button wipe = button(this, getString(R.string.browser_wipe), false);
            wipe.setTextColor(ERR);
            wipe.setOnClickListener(v -> confirmSheet(this, getString(R.string.browser_wipe_title),
                    getString(R.string.browser_wipe_body), getString(R.string.browser_wipe_action), true, () -> new Thread(() -> {
                        Browser.wipe(this);
                        runOnUiThread(() -> Toast.makeText(this, R.string.browser_wiped, Toast.LENGTH_SHORT).show());
                    }).start()));
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
            wp.topMargin = dp(this, 8);
            how.addView(wipe, wp);
            bc.addView(how, full());
        }
        group.addView(bc);
    }

    private void codexPairSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_codex_pair), 18));
        TextView code = monoText(this, "…", 34, TEXT);
        code.setTypeface(mono(this, 600));
        code.setLetterSpacing(0.08f);
        code.setTextIsSelectable(true);
        code.setGravity(Gravity.CENTER);
        code.setPaddingRelative(dp(this, 12), dp(this, 18), dp(this, 12), dp(this, 18));
        code.setBackground(rounded(this, BG, 16));
        LinearLayout.LayoutParams cp = full();
        cp.topMargin = dp(this, 14);
        c.addView(code, cp);
        TextView how = text(this, getString(R.string.codex_pair_getting), 13, MUTED);
        how.setPaddingRelative(0, dp(this, 12), 0, 0);
        c.addView(how);
        Button close = button(this, getString(R.string.terminal_close), false);
        Button copyCode = button(this, getString(R.string.signin_copy_code), true);
        copyCode.setEnabled(false);
        c.addView(sheetButtons(this, close, copyCode), topGap(16));
        Dialog d = bottomSheet(this, c);
        close.setOnClickListener(v -> d.dismiss());
        d.show();
        CodexRemote.pair((json, why) -> {
            if (isFinishing() || isDestroyed() || !d.isShowing()) return;
            if (json == null) {
                d.dismiss();
                Toast.makeText(this, getString(R.string.codex_pair_failed, why), Toast.LENGTH_LONG).show();
                return;
            }
            String manual = json.optString("manualPairingCode");
            long until = json.optLong("expiresAt") * 1000;
            if (until <= System.currentTimeMillis()) until = System.currentTimeMillis() + 10 * 60_000;
            code.setText(manual);
            how.setText(getString(R.string.codex_pair_text,
                    android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(until))));
            copyCode.setEnabled(true);
            copyCode.setOnClickListener(v -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Codex pairing code", manual));
                Toast.makeText(this, R.string.signin_code_copied, Toast.LENGTH_SHORT).show();
            });
        });
    }

    static java.util.List<Sessions.Session> termuxChats(android.content.Context c) {
        java.util.List<Sessions.Session> out = new java.util.ArrayList<>();
        if (!Linux.installed(c)) return out;
        java.io.File dir = new java.io.File(Linux.root(c), "root/.buddy/sessions");
        for (Sessions.Session s : ChatHub.get(c).sessions.all) {
            if (!s.messages.isEmpty() && !s.running && !new java.io.File(dir, s.id).isDirectory()) out.add(s);
        }
        return out;
    }

    /** The bundled components (third_party/ in the repo, packed into the APK) and their licence texts. */
    static String licenceText(android.content.Context c) {
        StringBuilder sb = new StringBuilder();
        for (String f : new String[]{"README.md", "proot-LICENSE.txt", "talloc-LICENSE.txt", "libandroid-shmem-LICENSE.txt",
                "jlatexmath-LICENSE.txt", "sherpa-onnx-LICENSE.txt"}) {
            try (java.io.InputStream in = c.getAssets().open("third_party/" + f)) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                if (sb.length() > 0) sb.append("\n\n──────── ").append(f).append(" ────────\n\n");
                sb.append(o.toString("UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return sb.toString();
    }

    /** The components Buddy brings along, each with its licence a tap away, then what the README says besides. */
    private void licences() {
        String readme = asset("third_party/README.md");
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.setup_licences), null);
        LinearLayout g = sheetGroup(this, c, null, 16);
        for (ThirdParty.Part p : ThirdParty.parts(readme)) {
            g.addView(linkRow(this, p.name, p.version + " · " + p.licence, null, v -> {
                LinearLayout one = column(this);
                sheetTitle(one, p.name, p.licence);
                if (!p.url.isEmpty()) {
                    TextView at = text(this, p.url, 13, ACCENT_TEXT);
                    at.setMinHeight(dp(this, 44));
                    at.setGravity(Gravity.CENTER_VERTICAL);
                    at.setOnClickListener(x -> openUrl(p.url));
                    one.addView(at, full());
                }
                TextView t = monoText(this, asset("third_party/" + p.file), 11, TEXT2);
                t.setTextIsSelectable(true);
                one.addView(t, topGap(8));
                bottomSheet(this, one).show();
            }));
        }
        for (String note : ThirdParty.notes(readme)) {
            TextView t = text(this, note, 13, TEXT2);
            t.setLineSpacing(dp(this, 2), 1f);
            t.setTextIsSelectable(true);
            c.addView(t, topGap(14));
        }
        bottomSheet(this, c).show();
    }

    private String asset(String path) {
        try (java.io.InputStream in = getAssets().open(path)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toString("UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }

    void openAgent(String agent) {
        startActivity(new Intent(this, SignInActivity.class).putExtra("agent", agent));
    }

    /** Which agent the "phone tools in your own sessions" command is for. */
    private String mcpAgent = "claude";

    /** Agents that can't answer chats yet (not installed or not signed in): greyed out in pickers. */
    java.util.Set<String> notReady() {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (Account a : Account.ALL) if (!SetupState.signedIn(this, a.agent)) s.add(a.agent);
        return s;
    }

    /** A greyed-out voice option was tapped: say which agent it needs, and offer to set it up. */
    private void needSignIn(String option) {
        String agent = "claude".equals(option) ? "claude" : "codex";
        confirmSheet(this, getString(R.string.setup_sign_in_first, Account.nameOf(agent)),
                getString("claude".equals(option) ? R.string.setup_needs_claude : R.string.setup_needs_chatgpt,
                        Account.nameOf(agent)),
                getString(R.string.setup_set_up_agent, Account.nameOf(agent)), false, () -> openAgent(agent));
    }

    /**
     * Another agent becomes the default one; its own step asks to install it if needed. If it can use the saved key
     * it also gets that key, unless it's on its plan: nobody asked to bill the key instead.
     */
    private void useInstead(String agent, Providers.P misfit) {
        Prefs.setBackend(this, agent);
        Providers.P key = misfit == null || Providers.forAgent(agent).isEmpty() ? null : Providers.forAgent(agent).get(0);
        if (key != null && key.fits(agent) && ("opencode".equals(agent) || !SetupState.ownModels(this, agent))) {
            Prefs.setAgentDefault(this, agent, Providers.ref(key, key.defaultModel()));
            ChatHub.get(this).changed();
        }
        Toast.makeText(this, getString(R.string.setup_default_brain_set, Account.nameOf(agent)), Toast.LENGTH_LONG).show();
        render();
    }

    /** Pick another agent that's ready as the default one (the setup card, when the default one isn't signed in). */
    private void switchDefaultSheet(java.util.List<String> ready, Providers.P key) {
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.agents_pick_title), 18);
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        for (String agent : ready) {
            Account a = Account.of(agent);
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(agentTile(this, agent));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            t.addView(title(this, a.name(), 15));
            t.addView(text(this, a.tagline(), 13, MUTED));
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                useInstead(agent, key);
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** Settings → MCP servers: the user's own servers, whose tools the agents get next to the phone's. */
    private View mcpRow() {
        List<String> names = new ArrayList<>();
        for (McpServers.S s : McpServers.all()) if (s.on) names.add(s.id);
        return toolLink(R.drawable.ms_layers, getString(R.string.mcp_title), names.isEmpty()
                ? getString(R.string.mcp_row_none) : android.text.TextUtils.join(", ", names), McpServersActivity.class);
    }

    /** Settings → Tools: every phone tool, each with a switch (ToolsActivity). */
    private View toolsRow() {
        int[] n = toolCount();
        return toolLink(R.drawable.ms_tune, getString(R.string.tools_title), getString(R.string.tools_row, n[0], n[1]), ToolsActivity.class);
    }

    /** A row of Tools and connections: its icon's tile, its name, what is on there now. */
    private View toolLink(int iconRes, String title, String now, Class<?> screen) {
        ListRow r = linkRow(this, title, now, null, v -> startActivity(new Intent(this, screen)));
        TextView line = (TextView) ((LinearLayout) r.getChildAt(0)).getChildAt(1);
        line.setMaxLines(2); // (somebody with twenty skills sees the first ones)
        line.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return lead(r, iconTile(this, iconRes));
    }

    /** Settings → Skills: instructions the agents share. */
    private View skillsRow() {
        List<String> names = new ArrayList<>();
        if (Linux.installed(this)) for (Skills.Skill s : Skills.enabled(this)) names.add("/" + s.name);
        return toolLink(R.drawable.ms_auto_awesome, getString(R.string.skills_title), names.isEmpty()
                ? getString(R.string.skills_row_none) : android.text.TextUtils.join(" ", names), SkillsActivity.class);
    }

    View navRow(int iconRes, String title, String sub, boolean on, Class<?> screen) {
        LinearLayout r = row(this);
        r.setPaddingRelative(0, dp(this, 10), 0, dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        FrameLayout ic = new FrameLayout(this);
        ic.setBackground(rounded(this, CARD2, 12));
        ic.addView(icon(this, iconRes, MUTED, 22), new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.CENTER));
        r.addView(ic, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        t.addView(title(this, title, 15));
        TextView s = text(this, sub, 13, on ? OK : MUTED);
        s.setMaxLines(2); // (a list of names can be long)
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPaddingRelative(0, dp(this, 2), 0, 0);
        t.addView(s);
        r.addView(t, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> startActivity(new Intent(this, screen)));
        return r;
    }

    private void openUrl(String url) {
        Ui.openLink(this, url);
    }
}
